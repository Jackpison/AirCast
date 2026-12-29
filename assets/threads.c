/* Draws the threads of light behind the home page as a loop without a seam, for devices that are too slow to draw
 * them live (the desktop app does: Renderer.kt). Everything repeats after PERIOD seconds.
 *   cc -O3 -march=native -ffast-math -fopenmp assets/threads.c -lm -o threads
 *   ./threads 1344 448 30 12 | ffmpeg -f rawvideo -pix_fmt rgb24 -s 1344x448 -r 30 -i - ... (see assets/README.md) */
#include <math.h>
#include <stdio.h>
#include <stdlib.h>

enum { COUNT = 64, AA = 2, BATCH = 12 };

static float step2(float a, float b, float x) { x = (x - a) / (b - a); x = x < 0 ? 0 : x > 1 ? 1 : x; return x * x * (3 - 2 * x); }
static void gold(float x, float c[3]) {
    static const float A[3] = {.10f, .055f, .006f}, B[3] = {.90f, .40f, .02f}, C[3] = {1.f, .72f, .30f};
    float a = step2(0, .55f, x), b = step2(.55f, 1, x);
    for (int i = 0; i < 3; i++) { float m = A[i] + (B[i] - A[i]) * a; c[i] = m + (C[i] - m) * b; }
}

/* One picture, W by H, at the angle t of the loop. */
static void draw(unsigned char *out, int W, int H, float t) {
    int w = W * AA, h = H * AA;
    float *light = malloc(sizeof(float) * h * 3), *sum = calloc(W * H * 3, sizeof(float));
    for (int x = 0; x < w; x++) {
        float px = (x + .5f - .5f * w) / h * 1.8f;
        for (int i = 0; i < h * 3; i++) light[i] = .0055f;
        for (int i = 0; i < COUNT; i++) {
            float k = i / (COUNT - 1.f), c[3];
            float y = .34f * sinf(px * 1.35f + t + k * 1.9f) * (.35f + .65f * k) + .13f * sinf(px * 2.9f - t + k * 4.2f) + (k - .5f) * .22f * sinf(px * .8f + 1.2f);
            float s = .5f + .5f * sinf(px * 1.1f + k * 3 - t), g = .35f + .65f * s * s, thin = .0016f + .0010f * sinf(k * 40);
            gold(.45f + .6f * g * k, c);
            float r = c[0] * g * .42f, gr = c[1] * g * .42f, b = c[2] * g * .42f, q = -1 / (thin * thin);
            float *lr = light, *lg = light + h, *lb = light + 2 * h;
#pragma omp simd
            for (int j = 0; j < h; j++) {
                float d = fabsf((.5f * h - j - .5f) / h * 1.8f - y), e = d * d * q;
                float a = (e > -20 ? expf(e) * .55f : 0) + .0011f / (d + .004f) * expf(-9 * d);
                lr[j] += r * a; lg[j] += gr * a; lb[j] += b * a;
            }
        }
        for (int c = 0; c < 3; c++) for (int j = 0; j < h; j++) { float v = light[c * h + j]; sum[(j / AA * W + x / AA) * 3 + c] += v > 4 ? 4 : v; }
    }
    unsigned seed = 1;
    for (int i = 0; i < W * H * 3; i++) {
        float c = sum[i] / (AA * AA);
        c = (c * (2.51f * c + .03f)) / (c * (2.43f * c + .59f) + .14f);
        if (i % 3 == 0) seed = seed * 1664525u + 1013904223u;
        c = powf(c > 0 ? c : 0, 1 / 2.2f) * 255 + (seed >> 8) / 16777216.f; /* a little noise instead of bands */
        out[i] = c > 255 ? 255 : c;
    }
    free(light); free(sum);
}

int main(int argc, char **argv) {
    if (argc < 5) return 2;
    int W = atoi(argv[1]), H = atoi(argv[2]), count = atoi(argv[3]) * atoi(argv[4]);
    size_t size = (size_t) W * H * 3;
    unsigned char *out = malloc(size * BATCH);
    for (int n = 0; n < count; n += BATCH) {
        int m = count - n < BATCH ? count - n : BATCH;
#pragma omp parallel for schedule(dynamic)
        for (int i = 0; i < m; i++) draw(out + size * i, W, H, 6.2831853f * (n + i) / count);
        if (fwrite(out, size, m, stdout) != (size_t) m) return 1;
    }
    return 0;
}
