# Keep JNA classes used by UniFFI Kotlin bindings
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keepclassmembers class com.sun.jna.Structure { *; }
-dontwarn java.awt.**

# Keep generated UniFFI bindings
-keep class uniffi.foldcomic_ffi.** { *; }
