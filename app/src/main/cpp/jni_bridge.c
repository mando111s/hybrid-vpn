#include <jni.h>
#include <android/log.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
#include <fcntl.h>

#define LOG_TAG "hev-socks5-tunnel-jni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

// Forward declarations from hev-socks5-tunnel
extern int hev_socks5_tunnel_main(int argc, char *argv[]);
extern void hev_socks5_tunnel_stop(void);
extern int hev_socks5_tunnel_is_running(void);
extern void hev_socks5_tunnel_get_stats(long long *rx, long long *tx);
extern void hev_socks5_tunnel_set_log_callback(void (*callback)(const char *msg));

// Global state
static JavaVM *g_jvm = NULL;
static jobject g_callback_obj = NULL;
static jmethodID g_log_callback_method = NULL;
static int g_tun_fd = -1;
static char *g_config_path = NULL;

// JNI callback for logging
static void jni_log_callback(const char *msg) {
    if (g_jvm && g_callback_obj && g_log_callback_method) {
        JNIEnv *env = NULL;
        int get_env_result = (*g_jvm)->GetEnv(g_jvm, (void **)&env, JNI_VERSION_1_6);
        if (get_env_result == JNI_EDETACHED) {
            if ((*g_jvm)->AttachCurrentThread(g_jvm, &env, NULL) != JNI_OK) {
                return;
            }
        } else if (get_env_result != JNI_OK) {
            return;
        }

        jstring jmsg = (*env)->NewStringUTF(env, msg);
        if (jmsg) {
            (*env)->CallVoidMethod(env, g_callback_obj, g_log_callback_method, jmsg);
            (*env)->DeleteLocalRef(env, jmsg);
        }

        if (get_env_result == JNI_EDETACHED) {
            (*g_jvm)->DetachCurrentThread(g_jvm);
        }
    }
    LOGI("%s", msg);
}

// Native method: TProxyStartService
JNIEXPORT jint JNICALL
Java_com_hybrid_vpn_service_tproxy_TProxyService_TProxyStartService(
    JNIEnv *env, jobject thiz, jstring configPath, jint tunFd) {

    const char *path = (*env)->GetStringUTFChars(env, configPath, NULL);
    if (!path) {
        LOGE("Failed to get config path");
        return -1;
    }

    g_tun_fd = tunFd;
    g_config_path = strdup(path);
    (*env)->ReleaseStringUTFChars(env, configPath, path);

    if (!g_config_path) {
        LOGE("Failed to duplicate config path");
        return -1;
    }

    LOGI("Starting TProxy with config: %s, tun_fd: %d", g_config_path, g_tun_fd);

    // Set up log callback
    hev_socks5_tunnel_set_log_callback(jni_log_callback);

    // Prepare arguments for hev_socks5_tunnel_main
    // We need to simulate command line arguments
    char *argv[] = {
        "hev-socks5-tunnel",
        "-c", g_config_path,
        "-f",  // foreground mode
        NULL
    };
    int argc = 4;

    // Save JVM for callbacks
    (*env)->GetJavaVM(env, &g_jvm);

    // Create global reference for callback object
    if (g_callback_obj) {
        (*env)->DeleteGlobalRef(env, g_callback_obj);
    }
    g_callback_obj = (*env)->NewGlobalRef(env, thiz);

    // Get log callback method
    jclass clazz = (*env)->GetObjectClass(env, thiz);
    if (clazz) {
        g_log_callback_method = (*env)->GetMethodID(env, clazz, "nativeLogCallback", "(Ljava/lang/String;)V");
        (*env)->DeleteLocalRef(env, clazz);
    }

    // Start the tunnel in a separate thread
    // For now, we'll run it directly (blocking) - in production this should be threaded
    int result = hev_socks5_tunnel_main(argc, argv);

    return result;
}

// Native method: TProxyStopService
JNIEXPORT jint JNICALL
Java_com_hybrid_vpn_service_tproxy_TProxyService_TProxyStopService(
    JNIEnv *env, jobject thiz) {

    LOGI("Stopping TProxy");

    if (g_callback_obj) {
        (*env)->DeleteGlobalRef(env, g_callback_obj);
        g_callback_obj = NULL;
    }
    g_log_callback_method = NULL;

    hev_socks5_tunnel_stop();

    if (g_config_path) {
        free(g_config_path);
        g_config_path = NULL;
    }
    g_tun_fd = -1;

    return 0;
}

// Native method: TProxyIsRunning
JNIEXPORT jboolean JNICALL
Java_com_hybrid_vpn_service_tproxy_TProxyService_TProxyIsRunning(
    JNIEnv *env, jobject thiz) {

    return hev_socks5_tunnel_is_running() ? JNI_TRUE : JNI_FALSE;
}

// Native method: TProxyGetStats
JNIEXPORT jlongArray JNICALL
Java_com_hybrid_vpn_service_tproxy_TProxyService_TProxyGetStats(
    JNIEnv *env, jobject thiz) {

    long long rx = 0, tx = 0;
    hev_socks5_tunnel_get_stats(&rx, &tx);

    jlongArray result = (*env)->NewLongArray(env, 2);
    if (result) {
        jlong stats[2] = {rx, tx};
        (*env)->SetLongArrayRegion(env, result, 0, 2, stats);
    }
    return result;
}

// Native method: TProxySetLogCallback
JNIEXPORT void JNICALL
Java_com_hybrid_vpn_service_tproxy_TProxyService_TProxySetLogCallback(
    JNIEnv *env, jobject thiz, jobject callback) {

    // The callback is handled via the thiz object in TProxyStartService
    // This method is kept for interface compatibility
    LOGI("Log callback set");
}