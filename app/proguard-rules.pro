# The FFmpeg extension is loaded reflectively by DefaultRenderersFactory and calls back over JNI.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
