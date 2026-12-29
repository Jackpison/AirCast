# Third-party code

| Folder | Upstream | Licence | Changes |
|---|---|---|---|
| `uxplay-lib` | [FDH2/UxPlay](https://github.com/FDH2/UxPlay) `lib/`, commit `026f9ba` | GPL-3.0 (files LGPL-2.1+) | See below |
| `libplist` | [libimobiledevice/libplist](https://github.com/libimobiledevice/libplist) 2.6.0 | LGPL-2.1+ | C sources only. `src/bplist.c`: the offset table is checked before it becomes a pointer |
| `openssl` | [OpenSSL](https://www.openssl.org/) 3.5 LTS | Apache-2.0 | Not in git. `build-openssl.sh` downloads, verifies and builds it |

## Changes to UxPlay

The desktop app also uses [LWJGL](https://www.lwjgl.org/) (BSD-3-Clause), and [FFmpeg](https://ffmpeg.org/) (LGPL-2.1+) through [JavaCPP Presets](https://github.com/bytedeco/javacpp-presets) (Apache-2.0). Gradle downloads them.

AirCast's changes are marked `AirCast` in the source where they are not obvious.

**Security**
- `pairing.c`: the last step of PIN pairing needs the proof step first. Without that check the session key was all zeros, so anyone on the network could compute the message and skip the PIN.
- `crypto.c`, `pairing.c`, `raop_handlers.h`: unusable keys, missing pairing steps and failed signatures refuse the client instead of ending the program or using keys that do not exist.
- `srp.c`, `raop_handlers.h`, `http_handlers.h`: faulty requests no longer lose memory, and `/fp-setup2` without data no longer reads beyond it. The tests run with leak checking.
- `raop.c`: a new client replaces the current one only after the viewer or the PIN has let it in. Video links need the same permission, and playlists are served to this device only.
- `airplay_video.c`, `http_handlers.h`: playlists are rewritten with growing, limited buffers. The original sizes could be too small.
- `http_request.c`: limits on address, header and body sizes; safe parsing of replies on the event connection.
- `raop_rtp_mirror.c`: a rejected codec setup no longer leaves its length behind.

**Behaviour**
- `mdnsd/dnssd_mdnsd.c`: the mDNS host name comes from the device id, not `gethostname()`.
- `httpd.c`: larger receive buffer, and request bodies grow by doubling.
- `airplay_video.c`: English is used when no language is set. This was a crash.
- `raop.c`, `raop_handlers.h`: a device's streams end before the app is told that it has gone. A last picture could open a new screen that nobody owned.
- `httpd.c`: connections that are removed on request go within a tenth of a second, and the port stays open for a new one.
- `raop_buffer.c`: sound waits a tenth of a second for a lost packet, not until the buffer is full. One lost packet could silence almost three seconds.
- `mdnsd/mdnsd.c`: announces on the address the app names, instead of guessing the network.

`native/test/fake_sender.py`, `attack_test.py` and `fuzz.py` check these.
