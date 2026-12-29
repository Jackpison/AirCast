# AirCast

[![CI](https://github.com/Jackpison/AirCast/actions/workflows/ci.yml/badge.svg)](https://github.com/Jackpison/AirCast/actions/workflows/ci.yml)

Show your phone or computer on the TV. AirCast is one free Android app that turns a Fire TV Stick, Android TV or Google TV into a wireless screen, and turns an Android phone into a sender.

No account, no ads, no paid features. Screens go straight from one device to the other over your home network.

![AirCast's home screen on a TV](docs/tv-home.png)

## What you can send

| From | How | Install anything? |
|---|---|---|
| iPhone, iPad, Mac | Control Centre › Screen Mirroring, or the AirPlay button in an app | No |
| Android phone | AirCast on the phone › Share | The same APK |
| Windows, Chromebook, Linux | Open the address shown on the TV in Chrome or Edge | No |
| Media apps on any device | Any DLNA app, such as BubbleUPnP or VLC | A DLNA app |
| Plex, Jellyfin, a NAS | AirCast on the TV › Media | No |

## Features

- **Up to four screens at once**, arranged to fit their shapes. Press OK to switch sound and controls between them.
- **Record** any mirrored screen, in 1080p or up to 4K where the video chip can do it. Copy recordings to a phone or computer through the browser.
- **Send the picture on** to a second TV that runs AirCast.
- **Rotate**, fill the screen, mute, and see the live connection speed.
- **You decide who connects:** approve new devices with the remote, ask for a PIN, or allow everyone at home.
- **Subtitles** for videos: add `.srt`, `.vtt` or `.ass` files from the browser.
- **4K by itself**, when the TV, its video chip, the network and the sending device can all do it. Otherwise 1080p.
- Hardware decoding, and an adjustable delay for games or weak Wi-Fi.
- **Updates in the app:** AirCast tells you about a new version and installs it. No need to visit a website on the TV again.
- Waits in the background and starts with the TV.

## Install on a Fire TV Stick

It needs Fire OS 6 or newer. Sticks with **Vega OS** cannot install Android apps, so AirCast does not run on them.

1. On the Fire TV, open **Settings › My Fire TV › About** and press OK on the device name seven times.
2. Go back and open **Developer options**.
3. Install **Downloader** from the Appstore, then allow it under **Developer options › Install unknown apps**.
4. In Downloader, open `github.com/Jackpison/AirCast/releases/latest/download/AirCast.apk` and choose **Install**.

Or install from a computer: turn on **ADB debugging** in Developer options, then run these with your TV's address.

```bash
adb connect 192.168.1.20
```

```bash
adb install AirCast.apk
```

### Updates

AirCast looks for a new version once a day while it is open, and shows it on the home screen. The first time, Android asks you to allow AirCast to install apps. You can also check under **Settings › Updates and about**, or switch the daily check off there.

An update is installed only if it matches the checksum on GitHub and is signed with the same key as the app you have.

### Let it open by itself

AirCast shows incoming screens whenever it is open. To let it also appear over other apps, Android wants one more permission, which Fire TV has no menu for:

```bash
adb shell appops set com.aircast.app SYSTEM_ALERT_WINDOW allow
```

On Android TV, Google TV and phones, use **Settings › Open by itself over other apps** in AirCast instead.

## 4K

| From | What decides |
|---|---|
| iPhone, iPad, Mac | Newer devices send HEVC above 1080p when the TV offers it. AirCast offers 4K on a 4K TV with an HEVC chip and a link of 200 Mbps or more. You can also choose the resolution yourself. A mirrored phone is never sharper than its own screen |
| Android phone | **Share › Picture quality**, up to what the phone can encode |
| Browser | **4K** under Picture on the page |
| Videos sent as a link, DLNA and media servers | The video itself. They are not reduced |

## Security

- New devices need your approval, or a PIN. Choose the PIN if people you don't know use your network: approval goes by the identity a device claims, which someone on the same network could copy.
- Screens from the AirCast app and browsers travel encrypted. DLNA does not encrypt; that is how DLNA works.
- Web pages you visit cannot control the TV, and links from other devices cannot reach files on it.
- AirCast collects nothing. The only internet address it contacts by itself is GitHub, for updates.
- Every change is tested against a simulated iPhone, a set of pairing attacks, and thousands of damaged requests, with memory checking on.

## Good to know

- **The Google Cast button will not list AirCast.** Google's apps accept only devices with a certificate from Google. Use AirCast on the phone, or a DLNA app.
- **Netflix and similar apps show a black picture** when mirrored. They block screen capture themselves.
- **One Apple device at a time.** Other senders can share alongside it.
- **Miracast is not included.** Android does not let ordinary apps receive it.
- **The browser shows a certificate warning.** The TV makes its own certificate, so no public authority can vouch for it. Choose Advanced, then Proceed.
- AirPlay support comes from reverse engineering by the open-source community. An Apple update could break it.

## What has been tested

| Part | How |
|---|---|
| AirPlay mirroring and sound | Against a simulated iPhone: every picture and sound packet arrives intact |
| AirPlay pairing and access | Attacks that try to skip the PIN or crash the app, and fuzzing with memory checks |
| Browser sharing | In real Chromium against the real receiver code, with picture, sound and PIN |
| DLNA, access control, recording layout, sync | Unit tests |
| Every screen of the app, on TV and phone | Rendered and driven with a simulated remote |
| The whole app on an emulated Android 11 TV | A simulated iPhone was approved with the remote and its picture played; an older version found, downloaded and installed an update |
| Real iPhone, Android phone and Fire TV Stick | **Not yet** |

## Build

You need JDK 17 or newer, and the Android SDK with NDK 27.2.12479018 and CMake 3.22.1.

```bash
export ANDROID_HOME=~/Android/Sdk
```

```bash
third_party/build-openssl.sh
```

```bash
./gradlew :app:assembleRelease
```

The APK appears in `app/build/outputs/apk/release/`. It is signed with your computer's debug key, so it cannot replace a released version: uninstall that first. To use your own key, see `app/build.gradle.kts`.

### Tests

```bash
./gradlew :core:test :app:testReleaseUnitTest
```

```bash
cmake -S native-test -B build/native-test && cmake --build build/native-test && ctest --test-dir build/native-test --output-on-failure
```

```bash
node web-test/cast.test.js "java -cp $(./gradlew -q :core:webDemoClasspath | tail -1) com.aircast.core.WebDemoKt"
```

The second needs Python with `cryptography`, and ffmpeg; the third needs Playwright and ffmpeg. GitHub runs all of them for every change.

### Release

1. Set `versionName` in `app/build.gradle.kts`, give that version a section in [CHANGELOG.md](CHANGELOG.md), and push.
2. On GitHub, open **Releases › Draft a new release**, type the tag `v` plus that version, such as `v0.1.1`, and publish. Leave the title and notes empty. Pushing the tag with git works too.

GitHub then tests, builds and signs the app, attaches `AirCast.apk`, and writes the title and notes from the changelog, which takes about ten minutes. It needs two repository secrets: `AIRCAST_KEYSTORE_BASE64` and `AIRCAST_KEYSTORE_PASSWORD`. Keep a copy of the key somewhere safe. Without it, installed apps can never be updated again.

### Where things are

- `core/`: protocols in plain Kotlin, namely the cast connection, DLNA, access control and sync
- `app/`: the Android app, and the browser pages in `app/src/main/assets/web`
- `third_party/`: the AirPlay library and its dependencies, listed in `third_party/README.md`
- `docs/`: the website

## Licence

GNU General Public License v3, because AirCast builds on [UxPlay](https://github.com/FDH2/UxPlay). See [LICENSE](LICENSE) and [third_party/README.md](third_party/README.md).

AirCast is an independent project. AirPlay, iPhone, iPad and Mac are trademarks of Apple Inc.; Fire TV is a trademark of Amazon; Google Cast, Android TV and Google TV are trademarks of Google LLC. None of these companies made or endorsed it.
