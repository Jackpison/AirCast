# AirCast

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
- **Record** any mirrored screen in 480p, 720p or 1080p. Copy recordings to a phone or computer through the browser.
- **Send the picture on** to a second TV that runs AirCast.
- **Rotate**, fill the screen, mute, and see the live connection speed.
- **You decide who connects:** approve new devices with the remote, ask for a PIN, or allow everyone at home.
- **Subtitles** for videos: add `.srt`, `.vtt` or `.ass` files from the browser.
- Up to 4K HEVC from devices that support it, hardware decoding, and an adjustable delay for games or weak Wi-Fi.
- Waits in the background and starts with the TV.

## Install on a Fire TV Stick

It needs Fire OS 6 or newer. Sticks with **Vega OS** cannot install Android apps, so AirCast does not run on them.

1. On the Fire TV, open **Settings › My Fire TV › About** and press OK on the device name seven times.
2. Go back and open **Developer options**.
3. Install **Downloader** from the Appstore, then allow it under **Developer options › Install unknown apps**.
4. In Downloader, open the address of the APK file and choose **Install**.

Or install from a computer: turn on **ADB debugging** in Developer options, then run these with your TV's address.

```bash
adb connect 192.168.1.20
```

```bash
adb install AirCast.apk
```

### Let it open by itself

AirCast shows incoming screens whenever it is open. To let it also appear over other apps, Android wants one more permission, which Fire TV has no menu for:

```bash
adb shell appops set com.aircast.app SYSTEM_ALERT_WINDOW allow
```

On Android TV, Google TV and phones, use **Settings › Open by itself over other apps** in AirCast instead.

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
| Browser sharing | In real Chromium against the real receiver code, with picture, sound and PIN |
| DLNA, access control, recording layout, sync | Unit tests |
| Every screen of the app, on TV and phone | Rendered and driven with a simulated remote |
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

The APK appears in `app/build/outputs/apk/release/`. It is signed with your computer's debug key. An APK built on a different computer has a different key, so uninstall the old one first, or set your own key as described in `app/build.gradle.kts`.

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

The second needs Python and ffmpeg; the third needs Playwright and ffmpeg.

### Where things are

- `core/`: protocols in plain Kotlin, namely the cast connection, DLNA, access control and sync
- `app/`: the Android app, and the browser pages in `app/src/main/assets/web`
- `third_party/`: the AirPlay library and its dependencies, listed in `third_party/README.md`
- `docs/`: the website

## Licence

GNU General Public License v3, because AirCast builds on [UxPlay](https://github.com/FDH2/UxPlay). See [LICENSE](LICENSE) and [third_party/README.md](third_party/README.md).

AirCast is an independent project. AirPlay, iPhone, iPad and Mac are trademarks of Apple Inc.; Fire TV is a trademark of Amazon; Google Cast, Android TV and Google TV are trademarks of Google LLC. None of these companies made or endorsed it.
