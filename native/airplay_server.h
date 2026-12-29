/* AirCast - plain C wrapper around the UxPlay AirPlay library.
 * Has no Android dependency: the desktop app and native/test use it too. */
#ifndef AIRCAST_AIRPLAY_SERVER_H
#define AIRCAST_AIRPLAY_SERVER_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    const char *name;           /* shown in the AirPlay menu */
    unsigned char hw_addr[6];   /* stable per-install device id */
    const char *languages;      /* preferred languages for videos, best first, such as "de-DE:en" */
    const char *key_file;       /* PEM file that keeps the pairing key */
    int width, height, fps;
    bool h265;                  /* offer HEVC (needed for 4K) */
    bool video_cast;            /* offer AirPlay video (URL/HLS) as well as mirroring */
    bool require_pin;           /* on-screen PIN for new devices */
    unsigned short port;        /* 0 = any */
    uint32_t ipv4;              /* address on the home network, network byte order; 0 = guess */
} ac_config_t;

typedef struct {
    double duration, position, seek_start, seek_duration;
    float rate;
    bool ready, buffer_empty, buffer_full, ended;
} ac_playback_t;

typedef struct {
    void (*video)(const uint8_t *data, int len, uint64_t pts_ns, bool h265);
    void (*video_size)(int width, int height, bool h265);
    void (*video_paused)(bool paused);
    /* ct: 2 = ALAC, 4 = AAC-LC, 8 = AAC-ELD; always 44.1 kHz stereo */
    void (*audio_format)(int ct, int samples_per_frame, bool with_screen);
    void (*audio)(const uint8_t *data, int len, uint64_t pts_ns, int ct);
    void (*audio_flush)(void);
    void (*volume)(float gain);                         /* 0..1 linear */
    void (*metadata)(const uint8_t *dmap, int len);     /* DMAP blob */
    void (*cover_art)(const uint8_t *image, int len);
    void (*progress)(double position_s, double duration_s);
    bool (*client_request)(const char *id, const char *model, const char *name);
    void (*client_paired)(const char *id, const char *public_key, const char *name);
    bool (*client_known)(const char *public_key);
    void (*show_pin)(const char *pin);
    void (*mirror_stopped)(void);
    void (*all_disconnected)(void);
    void (*play_url)(const char *url, float start_s);
    void (*seek)(float position_s);
    void (*rate)(float rate);
    void (*stop_url)(void);
    void (*playback_info)(ac_playback_t *out);
    void (*log)(int level, const char *msg);
} ac_callbacks_t;

/* Returns the TCP port, or a negative error. Only one server runs at a time. */
int ac_start(const ac_config_t *config, const ac_callbacks_t *callbacks);
void ac_stop(void);
/* Drops every client and keeps listening. Never call it from a callback. */
void ac_disconnect_clients(void);

#ifdef __cplusplus
}
#endif
#endif
