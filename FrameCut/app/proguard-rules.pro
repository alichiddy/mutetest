# Keep the yt-dlp Android bridge and FFmpeg/JNI-facing APIs intact.
# These libraries may load native components or use reflection.
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
-keep class com.yausername.youtubedl_android.mapper.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Preserve Kotlin serialization metadata used by serialization-based libraries.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class kotlinx.serialization.** { *; }

# Preserve Media3 extension/service entry points and generated Compose runtime metadata.
-keep class androidx.media3.** { *; }
