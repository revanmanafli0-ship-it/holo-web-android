# ProGuard / R8 rules for HoloWeb
# Preserve line numbers and source files for clean crash traces
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep all HoloWeb classes, models, and reflection helpers (e.g. Api* helpers, Tor shims, DB helpers)
-keep class org.holo.web.** { *; }
-keepclassmembers class org.holo.web.** { *; }

# Preserve TargetApi / RequiresApi helper methods
-keepclassmembers class * {
    @android.annotation.TargetApi <methods>;
}

# Keep KMP-Tor embedded daemon runtime & resource unpackers
-dontwarn java.lang.management.**
-dontwarn io.matthewnelson.**
-keep class io.matthewnelson.kmp.tor.** { *; }
-keepclassmembers class io.matthewnelson.kmp.tor.** { *; }

# Coroutines, Startup & Multidex
-dontwarn kotlinx.coroutines.**
-keep class kotlinx.coroutines.** { *; }
-keep class androidx.startup.** { *; }
-keep class * implements androidx.startup.Initializer { *; }
-keep class androidx.multidex.** { *; }


