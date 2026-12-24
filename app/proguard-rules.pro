# Add project specific ProGuard rules here.
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod,InnerClasses

# NewPipeExtractor & Mozilla Rhino keep rules (prevents R8 stripping JS eval engine)
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn javax.script.**
-dontwarn java.beans.**

# Room entities, DAOs, and generated database classes
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.cadence.music.data.local.** { *; }
-dontwarn androidx.room.**

# Media3 / ExoPlayer & MediaSession
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# OkHttp & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

# Coil 3
-keep class coil3.** { *; }
-dontwarn coil3.**

# Android Palette & Coroutines
-keep class androidx.palette.** { *; }
-dontwarn kotlinx.coroutines.**

# Persisted string enums stored in Room & DataStore (e.g., DownloadStatus, AudioQualityPreset)
-keep enum com.cadence.music.data.model.** { *; }
