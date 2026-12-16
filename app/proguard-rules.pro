# ProGuard rules for HybridVPN

# Keep native engine interfaces
-keep interface link.yggdrasil.yggstack.android.engine.NativeEngine { *; }
-keep interface link.yggdrasil.yggstack.android.engine.NativeLogCallback { *; }
-keep interface link.yggdrasil.yggstack.android.engine.NativePeersCallback { *; }
-keep interface link.yggdrasil.yggstack.android.engine.NativePingCallback { *; }
-keep class link.yggdrasil.yggstack.android.engine.EngineFactory { *; }

# Keep sing-box libbox classes
-keep class io.nekohasekai.libbox.** { *; }
-keep class io.nekohasekai.sfa.bg.** { *; }

# Keep SocksTun native classes
-keep class hev.sockstun.** { *; }

# Keep parcelable config classes
-keep class * implements android.os.Parcelable { *; }

# Keep Room entities and DAOs
-keep class com.hybrid.vpn.data.** { *; }

# Keep Compose view models
-keep class com.hybrid.vpn.ui.**ViewModel { *; }

# Keep AIDL interfaces
-keep interface com.hybrid.vpn.aidl.** { *; }

# Keep JNI classes
-keep class com.hybrid.vpn.jni.** { *; }

# Keep notification and service classes
-keep class com.hybrid.vpn.orchestrator.** { *; }
-keep class com.hybrid.vpn.receiver.** { *; }
-keep class com.hybrid.vpn.yggstack.** { *; }
-keep class com.hybrid.vpn.singbox.** { *; }
-keep class com.hybrid.vpn.sockstun.** { *; }

# OkHttp & Retrofit
-dontwarn okhttp3.**
-dontwarn retrofit2.**
-keep class okhttp3.** { *; }
-keep class retrofit2.** { *; }
-keepattributes Signature, *Annotation*, EnclosingMethod

# Kotlinx Serialization
-keep class kotlinx.serialization.** { *; }

# Coroutines
-keep class kotlinx.coroutines.** { *; }

# DNSJava
-dontwarn org.xbill.DNS.**
-keep class org.xbill.DNS.** { *; }

# JNA
-dontwarn com.sun.jna.**
-keep class com.sun.jna.** { *; }

# Material3
-dontwarn androidx.compose.material3.**
-keep class androidx.compose.material3.** { *; }

# Keep enum values
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}