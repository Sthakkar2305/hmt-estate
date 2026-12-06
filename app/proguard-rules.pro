# ==============================================================================
# HMT Estate (Himmatnagar, Sabarkantha) — Phase 5 R8 & ProGuard Hardening Rules
# ==============================================================================

# 1. Preserve source file & line numbers for production crash diagnostics while hiding original filenames
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# 2. Room Database Entities, DAOs, and Database Subclasses
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class com.example.data.** { *; }

# 3. Retrofit, OkHttp, and Moshi Reflection / Serialization Safety
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-keep class com.example.security.** { *; }
-keep class com.example.notifications.** { *; }

# 4. Kotlin Coroutines & Compose Runtime
-dontwarn kotlinx.coroutines.**
