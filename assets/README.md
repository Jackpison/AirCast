# Artwork

- `threads.c` draws the banner of the home page. The TV app plays it as a video, the desktop app draws it live.
- `banner.js` draws the README's two pictures from the website. The first one also appears in shared links.
- `buttons.js` draws the README's buttons.
- `logo.py` holds the logo and writes it everywhere: Android, the Fire TV tile, computers, the Windows installer, the browser page and the website. Change it there, never in the files it makes. It needs Node with Playwright, and Pillow.

```bash
cc -O3 -march=native -ffast-math -fopenmp assets/threads.c -lm -o threads
```

```bash
./threads 1344 448 30 12 | ffmpeg -f rawvideo -pix_fmt rgb24 -s 1344x448 -r 30 -i - -vf format=yuv420p -c:v libx264 -profile:v high \
  -preset slow -crf 21 -bf 0 -g 360 -colorspace bt709 -color_primaries bt709 -color_trc bt709 -movflags +faststart app/src/main/res/raw/threads.mp4
```

`-bf 0` and a single key frame matter: `LoopView.kt` sends the packets round and round without restarting the decoder.
