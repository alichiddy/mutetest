# Keep platform media callback signatures and classes referenced reflectively.
-keepclassmembers class * extends android.media.MediaCodec$Callback { *; }
-keep class com.alichiddy.clipforge.** { *; }
