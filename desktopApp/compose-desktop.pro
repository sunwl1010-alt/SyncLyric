-dontoptimize
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

-keep class com.synclyric.desktop.MainKt {
    public static void main(java.lang.String[]);
}
-keep class com.synclyric.** { *; }

# Kotlinx Serialization
-keepclassmembers class * {
    *** Companion;
}
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class **$$serializer { *; }
-keep class kotlinx.serialization.** { *; }

# Kotlin Coroutines
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# Ktor / OkHttp / SLF4J
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**

# JNA / Win32
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * extends com.sun.jna.Structure { *; }
-dontwarn com.sun.jna.**

# SQLite JDBC
-keep class org.sqlite.** { *; }
-dontwarn org.sqlite.**

# JmDNS / ZXing
-keep class javax.jmdns.** { *; }
-dontwarn javax.jmdns.**
-keep class com.google.zxing.** { *; }

# Compose Desktop / Skiko
-keep class org.jetbrains.skiko.** { *; }
-keep class org.jetbrains.skia.** { *; }
-keep class androidx.compose.** { *; }
-dontwarn org.jetbrains.skiko.**
-dontwarn org.jetbrains.skia.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn sun.misc.**
