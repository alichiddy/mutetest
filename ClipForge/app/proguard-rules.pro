# Keep platform media callback signatures when referenced reflectively.
-keepclassmembers class * extends android.media.MediaCodec$Callback { *; }
