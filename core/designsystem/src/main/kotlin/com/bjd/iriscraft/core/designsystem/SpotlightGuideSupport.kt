package com.bjd.iriscraft.core.designsystem

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

@Stable
class SpotlightRegistry {
    private val _targets = mutableStateMapOf<String, Rect>()
    val targets: Map<String, Rect> get() = _targets

    fun register(key: String, rect: Rect) {
        val prev = _targets[key]
        if (prev == null ||
            kotlin.math.abs(prev.left - rect.left) > 0.5f ||
            kotlin.math.abs(prev.top - rect.top) > 0.5f ||
            kotlin.math.abs(prev.right - rect.right) > 0.5f ||
            kotlin.math.abs(prev.bottom - rect.bottom) > 0.5f
        ) {
            _targets[key] = rect
        }
    }

    fun unregister(key: String) {
        _targets.remove(key)
    }

    fun resolveFirst(keys: List<String>): Rect? {
        for (k in keys) {
            val r = _targets[k]
            if (r != null && r.width > 1f && r.height > 1f) return r
        }
        return null
    }
}

val LocalSpotlightRegistry = staticCompositionLocalOf<SpotlightRegistry?> { null }

/**
 * Registers this composable's live root-window bounds into [LocalSpotlightRegistry]
 * so the spotlight walkthrough can shine directly onto the real UI element.
 */
fun Modifier.spotlightTarget(key: String): Modifier = composed {
    val registry = LocalSpotlightRegistry.current ?: return@composed this
    DisposableEffect(registry, key) {
        onDispose { registry.unregister(key) }
    }
    this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            val rect = coords.boundsInRoot()
            if (rect.width > 1f && rect.height > 1f) {
                registry.register(key, rect)
            }
        }
    }
}
