#include "airplay_server.h"

#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "dnssd.h"
#include "logger.h"
#include "mdnsd/mdnsd.h"
#include "raop.h"

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static raop_t *g_raop;
static dnssd_t *g_dnssd;
static ac_callbacks_t g_cb;
static bool g_pin;
static bool g_h265;
static unsigned short g_port;
static atomic_int g_connections;
static _Atomic double g_volume_db;

static void on_log(void *cls, int level, const char *msg) {
    (void) cls;
    g_cb.log(level, msg);
}

static void on_video(void *cls, raop_ntp_t *ntp, video_decode_struct *d) {
    (void) cls; (void) ntp;
    g_cb.video(d->data, d->data_len, d->ntp_time_remote, d->is_h265);
}

static void on_audio(void *cls, raop_ntp_t *ntp, audio_decode_struct *d) {
    (void) cls; (void) ntp;
    g_cb.audio(d->data, d->data_len, d->ntp_time_remote, d->ct);
}

static void on_video_pause(void *cls) { (void) cls; g_cb.video_paused(true); }
static void on_video_resume(void *cls) { (void) cls; g_cb.video_paused(false); }

static int on_codec_and_size(void *cls, video_codec_t codec, unsigned short ws, unsigned short hs,
                             unsigned short x, unsigned short y, unsigned short w, unsigned short h) {
    (void) cls; (void) x; (void) y; (void) w; (void) h;
    bool h265 = codec == VIDEO_CODEC_H265;
    if (h265 && !g_h265) return -1;
    g_cb.video_size(ws, hs, h265);
    return 0;
}

static void on_conn_init(void *cls) { (void) cls; atomic_fetch_add(&g_connections, 1); }

static void on_conn_destroy(void *cls) {
    (void) cls;
    if (atomic_fetch_sub(&g_connections, 1) != 1) return;
    raop_destroy_airplay_video(g_raop, -1);
    g_cb.all_disconnected();
}

static void on_conn_feedback(void *cls) { (void) cls; }

/* The picture's connection broke. Only what is connected right now goes: the device may already be coming back. */
static void on_conn_reset(void *cls, int reason) { (void) cls; (void) reason; raop_remove_known_connections(g_raop); }

static void on_audio_flush(void *cls) { (void) cls; g_cb.audio_flush(); }
static void on_video_flush(void *cls) { (void) cls; }

static void on_video_reset(void *cls, reset_type_t type) {
    (void) cls;
    switch (type) {
    case RESET_TYPE_NOHOLD:
        raop_destroy_airplay_video(g_raop, -1);
        g_cb.mirror_stopped();
        g_cb.stop_url();
        break;
    case RESET_TYPE_RTP_SHUTDOWN:
    case RESET_TYPE_RTP_TO_HLS_TEARDOWN:
        g_cb.mirror_stopped();
        break;
    case RESET_TYPE_HLS_SHUTDOWN:
        raop_destroy_airplay_video(g_raop, -1);
        g_cb.stop_url();
        break;
    case RESET_TYPE_HLS_EOS:
        g_cb.stop_url();
        break;
    default:
        break;
    }
}

static double on_get_volume(void *cls) { (void) cls; return atomic_load(&g_volume_db); }

/* AirPlay sends -30..0 dB for the slider, and -144 for mute. */
static void on_volume(void *cls, float db) {
    (void) cls;
    float gain;
    if (db <= -30.0f) {
        gain = 0.0f;
    } else {
        if (db > 0.0f) db = 0.0f;
        gain = powf(10.0f, db / 20.0f);
    }
    atomic_store(&g_volume_db, db < -30.0f ? -30.0 : (double) db);
    g_cb.volume(gain);
}

static void on_audio_format(void *cls, unsigned char *ct, unsigned short *spf, bool *screen,
                            bool *media, uint64_t *format) {
    (void) cls; (void) media; (void) format;
    g_cb.audio_format(*ct, *spf, *screen);
}

static void on_metadata(void *cls, const void *buf, int len) { (void) cls; g_cb.metadata(buf, len); }
static void on_cover(void *cls, const void *buf, int len) { (void) cls; g_cb.cover_art(buf, len); }
static void on_cover_stop(void *cls) { (void) cls; g_cb.cover_art(NULL, 0); }

static void on_progress(void *cls, uint32_t *start, uint32_t *curr, uint32_t *end) {
    (void) cls;
    /* RTP times wrap, so subtract as signed 32-bit values. */
    double pos = (int32_t) (*curr - *start) / 44100.0;
    double dur = (int32_t) (*end - *start) / 44100.0;
    g_cb.progress(pos < 0 ? 0 : pos, dur < 0 ? 0 : dur);
}

static void on_client_request(void *cls, char *id, char *model, char *name, bool *admit) {
    (void) cls;
    *admit = g_cb.client_request(id ? id : "", model ? model : "", name ? name : "");
}

static void on_register(void *cls, const char *id, const char *pk, const char *name) {
    (void) cls;
    g_cb.client_paired(id, pk, name);
}

static char g_languages[128];

static bool on_check_register(void *cls, const char *pk) { (void) cls; return g_cb.client_known(pk); }
static void on_show_pin(void *cls, char *pin) { (void) cls; g_cb.show_pin(pin); }

static const char *on_passwd(void *cls, int *len) {
    (void) cls;
    *len = g_pin ? -2 : 0;      /* -2: a PIN is used instead of a password */
    return NULL;
}

static void on_play(void *cls, const char *url, const float start) { (void) cls; g_cb.play_url(url, start); }
static void on_scrub(void *cls, const float pos) { (void) cls; g_cb.seek(pos); }
static void on_rate(void *cls, const float rate) { (void) cls; g_cb.rate(rate); }
static void on_stop(void *cls) { (void) cls; g_cb.stop_url(); }

static void on_playback_info(void *cls, playback_info_t *out) {
    (void) cls;
    ac_playback_t p;
    memset(&p, 0, sizeof(p));
    g_cb.playback_info(&p);
    out->position = p.ended ? -1.0 : p.position;
    out->duration = p.ended ? -1.0 : p.duration;
    out->seek_start = p.seek_start;
    out->seek_duration = p.seek_duration;
    out->rate = p.rate;
    out->ready_to_play = p.ready;
    out->playback_buffer_empty = p.buffer_empty;
    out->playback_buffer_full = p.buffer_full;
    out->playback_likely_to_keep_up = !p.buffer_empty;
}

static float on_playlist_remove(void *cls) {
    (void) cls;
    ac_playback_t p;
    memset(&p, 0, sizeof(p));
    g_cb.playback_info(&p);
    g_cb.rate(0.0f);
    return (float) p.position;
}

static void stop_locked(void) {
    if (g_dnssd) {
        dnssd_unregister_raop(g_dnssd);
        dnssd_unregister_airplay(g_dnssd);
    }
    if (g_raop) {
        raop_destroy(g_raop);
        g_raop = NULL;
    }
    if (g_dnssd) {
        dnssd_destroy(g_dnssd);
        g_dnssd = NULL;
    }
    atomic_store(&g_connections, 0);
}

int ac_start(const ac_config_t *c, const ac_callbacks_t *callbacks) {
    pthread_mutex_lock(&g_lock);
    int result = -1, err = 0;
    if (g_raop) stop_locked();

    g_cb = *callbacks;
    g_pin = c->require_pin;
    g_h265 = c->h265;
    atomic_store(&g_volume_db, 0.0);
    ntp_global_init();

    raop_callbacks_t cb;
    memset(&cb, 0, sizeof(cb));
    cb.audio_process = on_audio;
    cb.video_process = on_video;
    cb.video_pause = on_video_pause;
    cb.video_resume = on_video_resume;
    cb.conn_init = on_conn_init;
    cb.conn_destroy = on_conn_destroy;
    cb.conn_feedback = on_conn_feedback;
    cb.conn_reset = on_conn_reset;
    cb.audio_flush = on_audio_flush;
    cb.video_flush = on_video_flush;
    cb.video_reset = on_video_reset;
    cb.video_set_codec_and_size = on_codec_and_size;
    cb.audio_set_client_volume = on_get_volume;
    cb.audio_set_volume = on_volume;
    cb.audio_get_format = on_audio_format;
    cb.audio_set_metadata = on_metadata;
    cb.audio_set_coverart = on_cover;
    cb.audio_stop_coverart_rendering = on_cover_stop;
    cb.audio_set_progress = on_progress;
    cb.report_client_request = on_client_request;
    cb.register_client = on_register;
    cb.check_register = on_check_register;
    cb.display_pin = on_show_pin;
    cb.passwd = on_passwd;
    cb.on_video_play = on_play;
    cb.on_video_scrub = on_scrub;
    cb.on_video_rate = on_rate;
    cb.on_video_stop = on_stop;
    cb.on_video_playlist_remove = on_playlist_remove;
    cb.on_video_acquire_playback_info = on_playback_info;

    g_dnssd = dnssd_init(c->name, (int) strlen(c->name), (const char *) c->hw_addr, 6,
                         c->require_pin ? 1 : 0, &err);
    if (!g_dnssd) { result = -10 - abs(err); goto fail; }
    dnssd_set_airplay_features(g_dnssd, 0, c->video_cast);
    dnssd_set_airplay_features(g_dnssd, 4, c->video_cast);
    dnssd_set_airplay_features(g_dnssd, 42, c->h265);
    dnssd_set_airplay_features(g_dnssd, 27, c->require_pin);

    g_raop = raop_init(&cb);
    if (!g_raop) { result = -2; goto fail; }
    raop_set_log_callback(g_raop, on_log, NULL);
    snprintf(g_languages, sizeof(g_languages), "%s", c->languages ? c->languages : "en");
    raop_set_lang(g_raop, NULL, NULL, g_languages);     /* kept by the library */
    raop_set_log_level(g_raop, LOGGER_WARNING);

    char id[18];
    snprintf(id, sizeof(id), "%02X:%02X:%02X:%02X:%02X:%02X", c->hw_addr[0], c->hw_addr[1],
             c->hw_addr[2], c->hw_addr[3], c->hw_addr[4], c->hw_addr[5]);
    if (raop_init2(g_raop, 1, id, c->key_file)) {
        /* raop_destroy() needs a finished init, so this one is only freed. */
        free(g_raop);
        g_raop = NULL;
        result = -3;
        goto fail;
    }
    raop_set_plist(g_raop, "width", c->width);
    raop_set_plist(g_raop, "height", c->height);
    raop_set_plist(g_raop, "refreshRate", 60);
    raop_set_plist(g_raop, "maxFPS", c->fps);
    if (c->require_pin) raop_set_plist(g_raop, "pin", 0);   /* 0: a new random PIN each time */
    if (c->video_cast) raop_set_plist(g_raop, "hls", 1);
    raop_set_lang(g_raop, NULL, NULL, NULL);

    unsigned short tcp[2] = { 0, c->port };
    unsigned short udp[3] = { 0, 0, 0 };
    raop_set_tcp_ports(g_raop, tcp);
    raop_set_udp_ports(g_raop, udp);
    raop_set_dnssd(g_raop, g_dnssd);

    g_port = c->port;
    if (raop_start_httpd(g_raop, &g_port) < 0) {
        /* Taken, as on a Mac with its own AirPlay receiver. The announcement carries the port, so any other will do. */
        g_port = 0;
        if (raop_start_httpd(g_raop, &g_port) < 0) { result = -4; goto fail; }
    }
    raop_set_port(g_raop, g_port);

    mdnsd_prefer_ipv4(c->ipv4);
    if ((err = dnssd_register_raop(g_dnssd, g_port)) || (err = dnssd_register_airplay(g_dnssd, g_port))) {
        char why[80];
        snprintf(why, sizeof(why), "mDNS announcement failed: %s", strerror(abs(err)));
        g_cb.log(LOGGER_ERR, why);
        result = -5;
        goto fail;
    }
    result = g_port;
    pthread_mutex_unlock(&g_lock);
    return result;

fail:
    stop_locked();
    pthread_mutex_unlock(&g_lock);
    return result;
}

void ac_stop(void) {
    pthread_mutex_lock(&g_lock);
    stop_locked();
    pthread_mutex_unlock(&g_lock);
}

void ac_disconnect_clients(void) {
    pthread_mutex_lock(&g_lock);
    /* The port stays open, so a device can come straight back. */
    if (g_raop) raop_remove_known_connections(g_raop);
    pthread_mutex_unlock(&g_lock);
}
