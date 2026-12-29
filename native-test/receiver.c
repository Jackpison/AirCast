/* Desktop receiver: writes decoded callbacks to files so fake_sender.py can check them. */
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "airplay_server.h"

static FILE *video_file, *audio_file;
static int deny;
static volatile sig_atomic_t quit, drop;

#define SAY(...) do { printf(__VA_ARGS__); printf("\n"); fflush(stdout); } while (0)

static void video(const uint8_t *d, int n, uint64_t pts, bool h265) {
    static int frames;
    fwrite(d, 1, n, video_file); fflush(video_file);
    SAY("video %d pts=%llu h265=%d", ++frames, (unsigned long long) pts, h265);
}
static void video_size(int w, int h, bool h265) { SAY("size %dx%d h265=%d", w, h, h265); }
static void paused(bool p) { SAY("paused %d", p); }
static void audio_format(int ct, int spf, bool s) { SAY("audio_format ct=%d spf=%d screen=%d", ct, spf, s); }
static void audio(const uint8_t *d, int n, uint64_t pts, int ct) {
    uint32_t len = n;
    (void) pts;
    fwrite(&len, 4, 1, audio_file);
    fwrite(d, 1, n, audio_file); fflush(audio_file);
    SAY("audio in=%d ct=%d", n, ct);
}
static void nothing(void) {}
static void volume(float g) { SAY("volume %.3f", g); }
static void blob(const uint8_t *d, int n) { (void) d; SAY("blob %d", n); }
static void progress(double p, double d) { SAY("progress %.1f %.1f", p, d); }
static bool request(const char *id, const char *model, const char *name) {
    SAY("client id=%s model=%s name=%s", id, model, name);
    return !deny;
}
static void paired(const char *id, const char *pk, const char *name) { (void) pk; SAY("paired %s %s", id, name); }
static bool known(const char *pk) { (void) pk; return false; }
static void pin(const char *p) { SAY("pin %s", p); }
static void mirror_stopped(void) { SAY("mirror_stopped"); }
static void all_disconnected(void) { SAY("all_disconnected"); }
static void lost(void) { SAY("lost"); }
static void play(const char *u, float s) { SAY("play %s %.1f", u, s); }
static void seek(float s) { SAY("seek %.1f", s); }
static void rate(float r) { SAY("rate %.1f", r); }
static void stop_url(void) { SAY("stop_url"); }
static void info(ac_playback_t *o) { o->duration = 60; o->position = 5; o->rate = 1; o->ready = true; }
static void logger(int level, const char *msg) { fprintf(stderr, "[%d] %s\n", level, msg); }
static void on_signal(int s) { if (s == SIGUSR1) drop = 1; else quit = 1; }

int main(int argc, char **argv) {
    if (argc < 2) return 2;
    char path[512];
    deny = argc > 2 && !strcmp(argv[2], "deny");
    snprintf(path, sizeof(path), "%s/video.h264", argv[1]); video_file = fopen(path, "wb");
    snprintf(path, sizeof(path), "%s/audio.bin", argv[1]); audio_file = fopen(path, "wb");
    snprintf(path, sizeof(path), "%s/key.pem", argv[1]);
    ac_config_t c = { .name = "AirCast test", .hw_addr = {2, 0x11, 0x22, 0x33, 0x44, 0x55}, .key_file = path,
        .width = 1920, .height = 1080, .fps = 60, .video_cast = true,
        .require_pin = argc > 2 && !strcmp(argv[2], "pin") };
    ac_callbacks_t cb = { video, video_size, paused, audio_format, audio, nothing, volume, blob, blob, progress,
        request, paired, known, pin, mirror_stopped, all_disconnected, lost, play, seek, rate, stop_url, info, logger };
    signal(SIGTERM, on_signal); signal(SIGINT, on_signal); signal(SIGUSR1, on_signal);
    int port = ac_start(&c, &cb);
    SAY("port %d", port);
    if (port < 0) return 1;
    while (!quit) {
        usleep(20000);
        if (drop) { drop = 0; ac_disconnect_clients(); SAY("dropped"); }
    }
    ac_stop();
    SAY("bye");
    return 0;
}
