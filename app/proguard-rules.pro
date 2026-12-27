# --- ADB propio (libadb-android + Conscrypt + Bouncy Castle) ---
-keep class io.github.muntashirakon.** { *; }
-dontwarn io.github.muntashirakon.**
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn sun.security.**

# --- Shizuku ---
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# --- Servicios / receivers declarados en el manifiesto ---
-keep class com.leaf.installer.data.adb.AdbService { *; }
-keep class com.leaf.installer.data.adb.BootReceiver { *; }

# --- Compresión (commons-compress / xz / zip4j) ---
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn org.tukaani.xz.**
-dontwarn net.lingala.zip4j.**
-keep class org.apache.commons.compress.archivers.** { *; }
-keep class org.apache.commons.compress.compressors.** { *; }
-keep class org.tukaani.xz.** { *; }
-keep class net.lingala.zip4j.** { *; }
