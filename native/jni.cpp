// JNI layer for com.aircast.core.AirPlayNative.
#include <cstdio>
#include <cstdlib>
#ifdef __ANDROID__
#include <android/log.h>
#endif
#include <jni.h>
#include <pthread.h>

#include <cstring>

#include "airplay_server.h"

#define TAG "AirCastNative"

static JavaVM *g_vm;
static jobject g_listener;
static pthread_key_t g_detach_key;

static struct {
    jmethodID video, videoSize, videoPaused, audioFormat, audio, audioFlush, volume, metadata, coverArt, progress,
        clientRequest, clientPaired, clientKnown, showPin, mirrorStopped, allDisconnected, playUrl,
        seek, rate, stopUrl, playbackInfo;
} M;

// Android and other Javas disagree on the type of the first argument. As daemons, these threads cannot hold up the exit.
static jint attach(JNIEnv **e) {
#ifdef __ANDROID__
    return g_vm->AttachCurrentThread(e, nullptr);
#else
    return g_vm->AttachCurrentThreadAsDaemon(reinterpret_cast<void **>(e), nullptr);
#endif
}

// The library's threads are plain pthreads: attach on first use, detach when the thread ends.
static JNIEnv *env() {
    JNIEnv *e = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void **>(&e), JNI_VERSION_1_6) == JNI_EDETACHED) {
        if (attach(&e) != JNI_OK) abort();
        pthread_setspecific(g_detach_key, e);
    }
    return e;
}

// After an exception the result is undefined, and it must never let anyone in.
bool yes(JNIEnv *e, jboolean answer) { return !e->ExceptionCheck() && answer; }

// Local references would pile up on attached threads that never return to Java.
struct Frame {
    JNIEnv *e;
    Frame() : e(env()) { e->PushLocalFrame(16); }
    ~Frame() {
        if (e->ExceptionCheck()) {
            e->ExceptionDescribe();
            e->ExceptionClear();
        }
        e->PopLocalFrame(nullptr);
    }
};

static jbyteArray bytes(JNIEnv *e, const uint8_t *data, int len) {
    if (!data || len < 0) len = 0;
    jbyteArray a = e->NewByteArray(len);
    if (a && len) e->SetByteArrayRegion(a, 0, len, reinterpret_cast<const jbyte *>(data));
    return a;
}

// Names come from the network and may not be valid (modified) UTF-8, so pass them as bytes.
static jbyteArray text(JNIEnv *e, const char *s) {
    return bytes(e, reinterpret_cast<const uint8_t *>(s), s ? (int) strlen(s) : 0);
}

#define CALL(method, ...) f.e->CallVoidMethod(g_listener, M.method, ##__VA_ARGS__)

static void video(const uint8_t *d, int n, uint64_t pts, bool h265) {
    Frame f;
    jbyteArray a = bytes(f.e, d, n);
    if (a) CALL(video, a, (jlong) (pts / 1000), (jboolean) h265);
}
static void videoSize(int w, int h, bool h265) { Frame f; CALL(videoSize, w, h, (jboolean) h265); }
static void videoPaused(bool p) { Frame f; CALL(videoPaused, (jboolean) p); }
static void audioFormat(int ct, int spf, bool s) { Frame f; CALL(audioFormat, ct, spf, (jboolean) s); }
static void audio(const uint8_t *d, int n, uint64_t pts, int ct) {
    Frame f;
    jbyteArray a = bytes(f.e, d, n);
    if (a) CALL(audio, a, (jlong) (pts / 1000), ct);
}
static void audioFlush() { Frame f; CALL(audioFlush); }
static void volume(float g) { Frame f; CALL(volume, (jfloat) g); }
static void metadata(const uint8_t *d, int n) { Frame f; CALL(metadata, bytes(f.e, d, n)); }
static void coverArt(const uint8_t *d, int n) { Frame f; CALL(coverArt, bytes(f.e, d, n)); }
static void progress(double p, double d) { Frame f; CALL(progress, p, d); }
static bool clientRequest(const char *id, const char *model, const char *name) {
    Frame f;
    return yes(f.e, f.e->CallBooleanMethod(g_listener, M.clientRequest, text(f.e, id), text(f.e, model), text(f.e, name)));
}
static void clientPaired(const char *id, const char *pk, const char *name) {
    Frame f;
    CALL(clientPaired, text(f.e, id), text(f.e, pk), text(f.e, name));
}
static bool clientKnown(const char *pk) {
    Frame f;
    return yes(f.e, f.e->CallBooleanMethod(g_listener, M.clientKnown, text(f.e, pk)));
}
static void showPin(const char *pin) { Frame f; CALL(showPin, text(f.e, pin)); }
static void mirrorStopped() { Frame f; CALL(mirrorStopped); }
static void allDisconnected() { Frame f; CALL(allDisconnected); }
static void playUrl(const char *url, float start) { Frame f; CALL(playUrl, text(f.e, url), (jfloat) start); }
static void seek(float s) { Frame f; CALL(seek, (jfloat) s); }
static void rate(float r) { Frame f; CALL(rate, (jfloat) r); }
static void stopUrl() { Frame f; CALL(stopUrl); }
// Java fills: duration, position, seekStart, seekDuration, rate, ready, empty, full, ended.
static void playbackInfo(ac_playback_t *o) {
    Frame f;
    jdoubleArray a = f.e->NewDoubleArray(9);
    if (!a) return;
    CALL(playbackInfo, a);
    if (f.e->ExceptionCheck()) return;
    jdouble v[9];
    f.e->GetDoubleArrayRegion(a, 0, 9, v);
    o->duration = v[0]; o->position = v[1]; o->seek_start = v[2]; o->seek_duration = v[3];
    o->rate = (float) v[4];
    o->ready = v[5] != 0; o->buffer_empty = v[6] != 0; o->buffer_full = v[7] != 0; o->ended = v[8] != 0;
}
static void logLine(int level, const char *msg) {
#ifdef __ANDROID__
    int p = level <= 3 ? ANDROID_LOG_ERROR : level == 4 ? ANDROID_LOG_WARN : level <= 6 ? ANDROID_LOG_INFO : ANDROID_LOG_DEBUG;
    __android_log_write(p, TAG, msg);
#else
    if (level <= 4) fprintf(stderr, TAG ": %s\n", msg);
#endif
}

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    pthread_key_create(&g_detach_key, [](void *) { g_vm->DetachCurrentThread(); });
    return JNI_VERSION_1_6;
}

#define NATIVE(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_aircast_core_AirPlayNative_##name

NATIVE(jint, start)(JNIEnv *e, jobject, jobject listener, jbyteArray name, jbyteArray hw, jstring keyFile, jint w,
                    jint h, jint fps, jboolean h265, jboolean cast, jboolean pin, jint port, jstring languages, jbyteArray address) {
    ac_stop();
    if (g_listener) e->DeleteGlobalRef(g_listener);
    g_listener = e->NewGlobalRef(listener);
    jclass c = e->GetObjectClass(listener);
#define BIND(n, sig) if (!(M.n = e->GetMethodID(c, #n, sig))) return -100
    BIND(video, "([BJZ)V");
    BIND(videoSize, "(IIZ)V");
    BIND(videoPaused, "(Z)V");
    BIND(audioFormat, "(IIZ)V");
    BIND(audio, "([BJI)V");
    BIND(audioFlush, "()V");
    BIND(volume, "(F)V");
    BIND(metadata, "([B)V");
    BIND(coverArt, "([B)V");
    BIND(progress, "(DD)V");
    BIND(clientRequest, "([B[B[B)Z");
    BIND(clientPaired, "([B[B[B)V");
    BIND(clientKnown, "([B)Z");
    BIND(showPin, "([B)V");
    BIND(mirrorStopped, "()V");
    BIND(allDisconnected, "()V");
    BIND(playUrl, "([BF)V");
    BIND(seek, "(F)V");
    BIND(rate, "(F)V");
    BIND(stopUrl, "()V");
    BIND(playbackInfo, "([D)V");

    char nameBuf[64] = {0};
    jsize n = e->GetArrayLength(name);
    if (n > (jsize) sizeof(nameBuf) - 1) n = sizeof(nameBuf) - 1;
    e->GetByteArrayRegion(name, 0, n, reinterpret_cast<jbyte *>(nameBuf));

    ac_config_t cfg = {};
    cfg.name = nameBuf;
    e->GetByteArrayRegion(hw, 0, 6, reinterpret_cast<jbyte *>(cfg.hw_addr));
    if (e->ExceptionCheck()) return -101;
    const char *key = e->GetStringUTFChars(keyFile, nullptr);
    const char *langs = e->GetStringUTFChars(languages, nullptr);
    cfg.key_file = key;
    cfg.languages = langs;
    cfg.width = w; cfg.height = h; cfg.fps = fps;
    cfg.h265 = h265; cfg.video_cast = cast; cfg.require_pin = pin;
    cfg.port = (unsigned short) port;
    if (e->GetArrayLength(address) == 4) e->GetByteArrayRegion(address, 0, 4, reinterpret_cast<jbyte *>(&cfg.ipv4));

    ac_callbacks_t cb = {};
    cb.video = video; cb.video_size = videoSize; cb.video_paused = videoPaused;
    cb.audio_format = audioFormat; cb.audio = audio; cb.audio_flush = audioFlush; cb.volume = volume;
    cb.metadata = metadata; cb.cover_art = coverArt; cb.progress = progress;
    cb.client_request = clientRequest; cb.client_paired = clientPaired; cb.client_known = clientKnown;
    cb.show_pin = showPin; cb.mirror_stopped = mirrorStopped; cb.all_disconnected = allDisconnected;
    cb.play_url = playUrl; cb.seek = seek; cb.rate = rate;
    cb.stop_url = stopUrl; cb.playback_info = playbackInfo; cb.log = logLine;
    int port_or_error = ac_start(&cfg, &cb);
    e->ReleaseStringUTFChars(keyFile, key);
    e->ReleaseStringUTFChars(languages, langs);
    return port_or_error;
}

NATIVE(void, stop)(JNIEnv *, jobject) { ac_stop(); }
NATIVE(void, disconnectClients)(JNIEnv *, jobject) { ac_disconnect_clients(); }
