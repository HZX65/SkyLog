# Keep the Shizuku UserService class name and public API. Shizuku instantiates this
# class by name inside its privileged process, so R8 must not rename or remove it.
-keep class com.sky.log.privileged.SkyLogUserService { *; }
-keepnames class com.sky.log.privileged.SkyLogUserService

# AIDL interfaces, Stubs and callbacks are used through Binder reflection.
-keep class com.sky.log.ipc.** { *; }
-keep interface com.sky.log.ipc.** { *; }
-keepclassmembers class com.sky.log.ipc.** { *; }
-keep class * extends android.os.Binder { *; }

# Shizuku / Sui API and their hidden server interfaces.
-keep class rikka.shizuku.** { *; }
-keep interface rikka.shizuku.** { *; }
-keep class rikka.sui.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# NanoHTTPD is driven by its public serve() callback and a small amount of reflection.
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**

-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses
-keepattributes EnclosingMethod
