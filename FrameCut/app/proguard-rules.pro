# Keep the yt-dlp Android bridge and FFmpeg/JNI-facing APIs intact.
# These libraries may load native components or use reflection.
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
-keep class com.yausername.youtubedl_android.mapper.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keepclassmembers class * { @com.fasterxml.jackson.annotation.* *; }
-dontwarn com.fasterxml.jackson.databind.**
-keep class com.ytdlpdroid.** { *; }

# Commons Compress registers ZIP extra-field implementations by Class.newInstance().
# Preserve these classes so R8 cannot rename, merge, or otherwise rewrite that registry.
-keep class org.apache.commons.compress.archivers.zip.** { *; }
-keep class org.apache.commons.** { *; }
# commons-compress references the optional XZ for Java library (org.tukaani.xz), which AF does not bundle.
# Keeping all commons classes makes R8 report those references as missing classes, so silence them.
-dontwarn org.tukaani.xz.**

-keepclasseswithmembernames class * {
    native <methods>;
}

# Preserve Kotlin serialization metadata used by serialization-based libraries.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class kotlinx.serialization.** { *; }

# Preserve Media3 extension/service entry points and generated Compose runtime metadata.
-keep class androidx.media3.** { *; }
