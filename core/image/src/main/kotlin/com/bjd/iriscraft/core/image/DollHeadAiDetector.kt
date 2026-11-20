package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import com.bjd.iriscraft.core.model.EyeSocketAnchorBox
import com.bjd.iriscraft.core.model.NormalizedPoint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * On-device offline AI + CV two-tier doll-head auto-crop & pixel-exact eye-socket detector:
 * - Tier 1: Google ML Kit offline neural Face Detection (`CONTOUR_MODE_ALL`) for realistic BJD/SD/vinyl doll faces.
 * - Tier 2: Bilateral symmetry + clay/resin saliency CV detector for blank sculpts ("素头"),
 *   anime MDD/DD/OB11 heads, or close-up crops where human-trained models abstain.
 * Both tiers refine coarse eye contours onto exact pixel eyelid rims via [DollHeadSocketAnalyzer.extractExactEyeSocketsBitmap].
 */
object DollHeadAiDetector {

    data class DollHeadAutoCutoutResult(
        val maskBitmap: Bitmap,
        val leftContour: List<NormalizedPoint>,
        val rightContour: List<NormalizedPoint>,
        val leftSocket: EyeSocketAnchorBox?,
        val rightSocket: EyeSocketAnchorBox?,
        val method: String,
        val baseMaskBitmap: Bitmap? = null
    )

    data class DollHeadFullProcessResult(
        val croppedHeadBitmap: Bitmap,
        val baseExactMaskBitmap: Bitmap?,
        val displayMaskBitmap: Bitmap?,
        val leftContour: List<NormalizedPoint>,
        val rightContour: List<NormalizedPoint>,
        val leftSocket: EyeSocketAnchorBox?,
        val rightSocket: EyeSocketAnchorBox?,
        val method: String,
        val wasAutoCropped: Boolean,
        val cropReason: String
    )

    private data class MlKitFaceDetection(
        val faceRect: DollHeadSocketAnalyzer.NormalizedRect,
        val leftContour: List<NormalizedPoint>,
        val rightContour: List<NormalizedPoint>,
        val absYawDeg: Float
    )

    suspend fun detectCropAndCutoutDollHead(
        rawHeadBitmap: Bitmap,
        expandRatio: Float = 0.0f,
        featherRatio: Float = 0.04f
    ): DollHeadFullProcessResult {
        if (rawHeadBitmap.isRecycled || rawHeadBitmap.width < 32 || rawHeadBitmap.height < 32) {
            return DollHeadFullProcessResult(
                croppedHeadBitmap = rawHeadBitmap,
                baseExactMaskBitmap = null,
                displayMaskBitmap = null,
                leftContour = emptyList(),
                rightContour = emptyList(),
                leftSocket = null,
                rightSocket = null,
                method = "",
                wasAutoCropped = false,
                cropReason = "invalid-bitmap"
            )
        }

        val mlKitHint = runCatching { detectBestFrontFaceWithMlKit(rawHeadBitmap) }.getOrNull()
        val cropRes = withContext(Dispatchers.Default) {
            DollHeadSocketAnalyzer.autoCropFrontDollHeadBitmap(
                source = rawHeadBitmap,
                mlKitFrontFaceHint = mlKitHint?.faceRect
            )
        }
        val cutout = detectAndCutoutEyeSockets(
            headBitmap = cropRes.bitmap,
            expandRatio = expandRatio,
            featherRatio = featherRatio
        )

        return DollHeadFullProcessResult(
            croppedHeadBitmap = cropRes.bitmap,
            baseExactMaskBitmap = cutout?.baseMaskBitmap,
            displayMaskBitmap = cutout?.maskBitmap,
            leftContour = cutout?.leftContour.orEmpty(),
            rightContour = cutout?.rightContour.orEmpty(),
            leftSocket = cutout?.leftSocket,
            rightSocket = cutout?.rightSocket,
            method = cutout?.method.orEmpty(),
            wasAutoCropped = cropRes.wasCropped,
            cropReason = cropRes.selectedPanelReason
        )
    }

    suspend fun detectAndCutoutEyeSockets(
        headBitmap: Bitmap,
        expandRatio: Float = 0.0f,
        featherRatio: Float = 0.04f
    ): DollHeadAutoCutoutResult? {
        if (headBitmap.isRecycled || headBitmap.width < 32 || headBitmap.height < 32) {
            return null
        }
        val (maskW, maskH) = computeMaskSize(headBitmap.width, headBitmap.height)

        // Obtain coarse eye contours: Tier 1 ML Kit Face Contour -> Tier 2 BJD-aware CV Pair
        val mlKitFace = runCatching { detectBestFrontFaceWithMlKit(headBitmap) }.getOrNull()
        val seedLeft: List<NormalizedPoint>
        val seedRight: List<NormalizedPoint>
        val usedMlKit: Boolean
        var fallbackLeftBox: EyeSocketAnchorBox? = null
        var fallbackRightBox: EyeSocketAnchorBox? = null

        if (mlKitFace != null) {
            val cvPair = withContext(Dispatchers.Default) {
                DollHeadSocketAnalyzer.detectBjdEyePairCvBitmap(headBitmap)
            }
            seedLeft = selectFullerEyeSeedContour(
                mlContour = mlKitFace.leftContour,
                cvContour = cvPair?.leftContour,
                cvBox = cvPair?.leftSocket
            )
            seedRight = selectFullerEyeSeedContour(
                mlContour = mlKitFace.rightContour,
                cvContour = cvPair?.rightContour,
                cvBox = cvPair?.rightSocket
            )
            usedMlKit = true
        } else {
            val cvPair = withContext(Dispatchers.Default) {
                DollHeadSocketAnalyzer.detectBjdEyePairCvBitmap(headBitmap)
                    ?: DollHeadSocketAnalyzer.autoDetectDollEyeSocketsCvBitmap(headBitmap)
            } ?: return null
            seedLeft = cvPair.leftContour
            seedRight = cvPair.rightContour
            fallbackLeftBox = cvPair.leftSocket
            fallbackRightBox = cvPair.rightSocket
            usedMlKit = false
        }

        // Refine coarse contours onto exact per-pixel eyelid / orbital rims
        val exact = withContext(Dispatchers.Default) {
            DollHeadSocketAnalyzer.extractExactEyeSocketsBitmap(
                headBitmap = headBitmap,
                seedLeftContour = seedLeft,
                seedRightContour = seedRight,
                targetMaskWidth = maskW,
                targetMaskHeight = maskH
            )
        }

        if (exact.socketCount >= 1) {
            val (displayMask, detectedSockets) = withContext(Dispatchers.Default) {
                val disp = DollHeadSocketAnalyzer.applyDistanceExpandAndFeatherBitmap(
                    baseMaskBitmap = exact.baseMaskBitmap,
                    expandRatio = expandRatio,
                    featherRatio = featherRatio
                )
                val sockets = DollHeadSocketAnalyzer.detectEyeSocketsFromBitmap(disp)
                disp to sockets
            }
            return DollHeadAutoCutoutResult(
                maskBitmap = displayMask,
                leftContour = exact.leftContour,
                rightContour = exact.rightContour,
                leftSocket = detectedSockets.left ?: exact.leftSocket,
                rightSocket = detectedSockets.right ?: exact.rightSocket,
                method = if (usedMlKit) "AI_EXACT" else "CV_EXACT",
                baseMaskBitmap = exact.baseMaskBitmap
            )
        }

        if (!exact.baseMaskBitmap.isRecycled) {
            exact.baseMaskBitmap.recycle()
        }

        // Contour rasterization fallback when pixel segmentation found 0 sockets
        val maskBmp = withContext(Dispatchers.Default) {
            DollHeadSocketAnalyzer.rasterizeEyeContoursToMaskBitmap(
                leftContour = seedLeft,
                rightContour = seedRight,
                w = maskW,
                h = maskH,
                expandRatio = expandRatio,
                featherRatio = featherRatio
            )
        }
        val leftBox = DollHeadSocketAnalyzer.contourToAnchorBox(
            DollHeadSocketAnalyzer.expandContourAroundCentroid(seedLeft, expandRatio)
        ) ?: fallbackLeftBox
        val rightBox = DollHeadSocketAnalyzer.contourToAnchorBox(
            DollHeadSocketAnalyzer.expandContourAroundCentroid(seedRight, expandRatio)
        ) ?: fallbackRightBox

        return DollHeadAutoCutoutResult(
            maskBitmap = maskBmp,
            leftContour = seedLeft,
            rightContour = seedRight,
            leftSocket = leftBox,
            rightSocket = rightBox,
            method = if (usedMlKit) "AI_CONTOUR" else "CV_SYMMETRY",
            baseMaskBitmap = null
        )
    }

    private suspend fun detectBestFrontFaceWithMlKit(
        headBitmap: Bitmap
    ): MlKitFaceDetection? {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setMinFaceSize(0.15f)
            .build()

        val client = FaceDetection.getClient(options)
        val faces: List<Face> = try {
            val image = InputImage.fromBitmap(headBitmap, 0)
            suspendCancellableCoroutine { cont ->
                client.process(image)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(result)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
        } finally {
            client.close()
        }

        val w = headBitmap.width.toFloat().coerceAtLeast(1f)
        val h = headBitmap.height.toFloat().coerceAtLeast(1f)
        val totalArea = (w * h).coerceAtLeast(1f)

        val candidates = faces.sortedByDescending { face ->
            val areaNorm = (face.boundingBox.width().toFloat() * face.boundingBox.height().toFloat()) / totalArea
            val absYaw = abs(face.headEulerAngleY)
            val frontBonus = if (absYaw <= 38f) 1000f else 0f
            frontBonus + areaNorm * 100f - absYaw * 4f
        }

        for (face in candidates) {
            val leftC = face.getContour(FaceContour.LEFT_EYE)?.points.orEmpty()
            val rightC = face.getContour(FaceContour.RIGHT_EYE)?.points.orEmpty()
            if (leftC.size < 4 || rightC.size < 4) continue

            val normA = leftC.map { pt ->
                NormalizedPoint((pt.x / w).coerceIn(0.01f, 0.99f), (pt.y / h).coerceIn(0.01f, 0.99f))
            }
            val normB = rightC.map { pt ->
                NormalizedPoint((pt.x / w).coerceIn(0.01f, 0.99f), (pt.y / h).coerceIn(0.01f, 0.99f))
            }
            val ordered = listOf(normA, normB).sortedBy { pts ->
                pts.sumOf { it.x.toDouble() } / pts.size.coerceAtLeast(1)
            }
            val bb = face.boundingBox
            val faceRect = DollHeadSocketAnalyzer.NormalizedRect(
                left = (bb.left / w).coerceIn(0f, 1f),
                top = (bb.top / h).coerceIn(0f, 1f),
                right = (bb.right / w).coerceIn(0f, 1f),
                bottom = (bb.bottom / h).coerceIn(0f, 1f)
            )
            return MlKitFaceDetection(
                faceRect = faceRect,
                leftContour = ordered[0],
                rightContour = ordered[1],
                absYawDeg = abs(face.headEulerAngleY)
            )
        }
        return null
    }

    private fun selectFullerEyeSeedContour(
        mlContour: List<NormalizedPoint>,
        cvContour: List<NormalizedPoint>?,
        cvBox: EyeSocketAnchorBox?
    ): List<NormalizedPoint> {
        if (cvContour.isNullOrEmpty() || cvBox == null) return mlContour
        val mlBox = DollHeadSocketAnalyzer.contourToAnchorBox(mlContour) ?: return mlContour
        val closeCenter = abs(cvBox.centerX - mlBox.centerX) <= 0.08f &&
            abs(cvBox.centerY - mlBox.centerY) <= 0.08f
        val cvFullerVertical = cvBox.halfHeight > mlBox.halfHeight * 1.15f &&
            cvBox.halfWidth <= mlBox.halfWidth * 1.35f &&
            cvBox.halfHeight <= mlBox.halfWidth * 1.10f
        return if (closeCenter && cvFullerVertical) cvContour else mlContour
    }

    fun computeMaskSize(width: Int, height: Int): Pair<Int, Int> {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val maxDim = kotlin.math.max(w, h)
        if (maxDim <= 1280) {
            return w.coerceAtLeast(128) to h.coerceAtLeast(128)
        }
        val maxSide = 1280f
        return if (w >= h) {
            1280 to (h * maxSide / w).roundToInt().coerceIn(128, 1280)
        } else {
            (w * maxSide / h).roundToInt().coerceIn(128, 1280) to 1280
        }
    }
}
