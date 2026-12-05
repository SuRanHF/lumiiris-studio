# Preserve crash stack traces & diagnostics line numbers
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# kotlinx.serialization
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.bjd.iriscraft.core.model.**$$serializer { *; }
-keepclassmembers class com.bjd.iriscraft.core.model.** { *** Companion; }
-keepclasseswithmembers class com.bjd.iriscraft.core.model.** { kotlinx.serialization.KSerializer serializer(...); }
-keep @kotlinx.serialization.Serializable class com.bjd.iriscraft.core.model.** { *; }

# Keep model classes intact for JSON serialization & diagnostics
-keep class com.bjd.iriscraft.core.model.** { *; }

# ML Kit face detection & GMS
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# OkHttp & Okio
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# UI & styling libraries
-dontwarn top.yukonga.miuix.**
-dontwarn io.github.robinpcrd.cupertino.**
-dontwarn dev.chrisbanes.haze.**
-dontwarn com.kyant.backdrop.**
-dontwarn com.github.skydoves.**
