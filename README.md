# AirCast

[![CI](https://github.com/Jackpison/AirCast/actions/workflows/ci.yml/badge.svg)](https://github.com/Jackpison/AirCast/actions/workflows/ci.yml)

Show your phone on the big screen. AirCast is a free app that turns a Fire TV Stick, Android TV, Google TV, Windows PC, Mac, Linux PC, Steam Deck or Raspberry Pi into a wireless screen.

No account, no ads, no paid features. Screens go straight from one device to the other over your home network.

![AirCast's home screen on a TV](docs/tv-home.png)

## Download

Every release has a file for each device. The [website](https://jackpison.github.io/AirCast/#download) links to the newest ones.

| To receive on | File |
|---|---|
| Fire TV with Fire OS 6 or newer | `AirCast-X.Y.Z-TV.apk` |
| Android TV and Google TV with Android 7.1 or newer | `AirCast-X.Y.Z-TV.apk` |
| Windows 10 or 11 | Installer `AirCast-X.Y.Z-Windows-setup.exe`, or portable `AirCast-X.Y.Z-Windows-portable.zip` |
| Mac | `AirCast-X.Y.Z-macOS-AppleSilicon.dmg`, or `-macOS-Intel.dmg` |
| Linux, Steam Deck | `AirCast-X.Y.Z-Linux.AppImage`, or `-Linux.deb` |
| Raspberry Pi 4 and 5, 64-bit | `AirCast-X.Y.Z-RaspberryPi.deb` |

| To send from | File |
|---|---|
| Android phone or tablet, Android 7.1 or newer | `AirCast-X.Y.Z-Android.apk` |
| iPhone, iPad, Mac, or any browser | Nothing |

`TV.apk` runs on all of these TVs. `TV-arm32.apk` (most Fire TV Sticks), `TV-arm64.apk`, `TV-x86.apk` and `TV-x86_64.apk` are the same app for one processor each, and about a third of the size.

It does not run on Fire TV Sticks with Vega OS, on Samsung, LG or Roku TVs, or on Apple TV. Connect a computer or an Android TV box to those.

## What you can send

| From | How | Install anything? |
|---|---|---|
| iPhone, iPad, Mac | Control Centre › Screen Mirroring, or the AirPlay button in an app | No |
| Android phone | AirCast on the phone › Share. Choose the TV, or scan the code on it. The quick settings button connects to the last TV | The phone app |
| Windows, Chromebook, Linux | Open the address shown on the big screen in Chrome or Edge. For sound, switch on **Also share audio** in the browser's window | No |
| Media apps on any device | Any DLNA app, such as BubbleUPnP or VLC | A DLNA app |
| Plex, Jellyfin, a NAS | AirCast on the TV › Media | No |

## Features

On a TV:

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
- **Problem report** under Help › Something is not working: versions, settings and recent messages for whoever helps you, without names, addresses, links or codes.

On a computer, AirCast receives the same senders, up to four at once, in a window or full screen, with approval or a PIN. It records them, and plays the videos, music and photos in your own folders. The second TV, media servers and subtitles are only in the TV app. It tells you about new versions, and you download them yourself.

## Install

### On a Fire TV Stick

It needs Fire OS 6 or newer. Sticks with **Vega OS** cannot install Android apps, so AirCast does not run on them.

1. On the Fire TV, open **Settings › My Fire TV › About** and press OK on the device name seven times.
2. Go back and open **Developer options**.
3. Install **Downloader** from the Appstore, then allow it under **Developer options › Install unknown apps**.
4. In Downloader, open `jackpison.github.io/AirCast`, choose **Download for TV**, then **Install**.

On Android TV and Google TV the steps are the same, with Downloader from the Play Store.

Or install from a computer: turn on **ADB debugging** in Developer options, then run these with your TV's address.

```bash
adb connect 192.168.1.20
```

```bash
adb install AirCast-*-TV.apk
```

### On an Android phone

Install `AirCast-X.Y.Z-Android.apk`. It does not come from the Play Store, so **Google Play Protect** may warn about it or stop it, because it does not know the app and the app can capture the screen. The phone app asks for no permission it does not need: it cannot start by itself or draw over other apps, it uses the camera only while you scan a code, and Android asks you before each update is installed. If you trust the file, choose **More details › Install anyway**.

### On a computer

The packages come from this repository's own build, but are not signed with a paid certificate.

- **Windows installer:** choose *Only for me* (no administrator needed) or everyone on the computer. A new version installs over the old one and keeps your settings.
- **Windows portable:** unzip it anywhere, even on a USB stick, and open `AirCast.exe`. Settings stay in its `Data` folder.
- **Windows, either one:** at the blue warning, choose **More info › Run anyway**. When Windows asks, allow AirCast on private networks, or no device can find it.
- **Mac:** open the file and drag AirCast to Applications. Open it once, then allow it under **System Settings › Privacy & Security › Open Anyway**. Allow it to find devices on the local network. If your Mac's own AirPlay Receiver is on, both names appear on the iPhone.
- **Linux and Steam Deck:** make the AppImage executable, then open it. On the Steam Deck, use desktop mode.
- **Raspberry Pi and Debian:** `sudo apt install ./AirCast-*.deb`

If a firewall is on, open TCP ports 7000, 8080 and 8444 and the UDP ports for discovery (1900 and 5353) for your home network. AirPlay also uses other UDP and TCP ports, chosen each time.

### Updates

On TVs and phones, AirCast looks for a new version once a day while it is open, and shows it on its first page or under Settings. The first time, Android asks you to allow AirCast to install apps. You can also check under **Settings › Updates**, or switch the daily check off there.

An update is installed only if it matches the checksum on GitHub and is signed with the same key as the app you have.

### Let it open by itself

AirCast shows incoming screens whenever it is open. To let it also appear over other apps, Android wants one more permission, which Fire TV has no menu for:

```bash
adb shell appops set io.github.jackpison.aircast SYSTEM_ALERT_WINDOW allow
```

On Android TV, Google TV and phones, use **Settings › General › Open by itself over other apps** in AirCast instead.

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

- **An Android phone needs the AirCast app to share its screen.** The Google Cast button will not list AirCast, because Google's apps accept only devices with a certificate from Google. DLNA apps work without it.
- **Netflix and similar apps show a black picture** when mirrored. They block screen capture themselves.
- **One Apple device at a time.** Other senders can share alongside it.
- **Miracast is not included.** Android does not let ordinary apps receive it.
- **The browser shows a certificate warning.** The TV makes its own certificate, so no public authority can vouch for it. Choose Advanced, then Proceed.
- AirPlay support comes from reverse engineering by the open-source community. An Apple update could break it.

## What has been tested

| Part | How |
|---|---|
| AirPlay mirroring and sound | Against a simulated iPhone: every picture and sound packet arrives intact, also when the network loses every tenth piece of sound |
| AirPlay pairing and access | Attacks that try to skip the PIN or crash the app, and fuzzing with memory checks |
| Browser sharing | In real Chromium against the real receiver code, with picture, sound and PIN |
| Connecting and leaving | A simulated iPhone connects 20 times and leaves in five ways, half of the time coming straight back |
| DLNA, access control, recording layout, sync | Unit tests |
| Windows, Mac, Linux and Raspberry Pi | Built, tested and started on each system by GitHub, including a recording. The Windows installer installs, updates and uninstalls there, and the portable zip keeps its settings in its folder. On Linux, a simulated iPhone's picture and sound were played too |
| Scanning a code | The codes that TV and computer draw are read back, also noisy, dim, turned and light on dark. With a real camera: **not yet** |
| Problem report | What is private is taken out: names, addresses, links, codes and ids |
| Every screen of the app, on TV and phone | Rendered and driven with a simulated remote |
| The whole app on an emulated Android 11 TV | A simulated iPhone was approved with the remote, and its picture and sound played; an older version found, downloaded and installed an update |
| Real iPhone 15 Pro Max to a Fire TV Stick and an Android TV | Picture and sound work well with 0.2.0 on the Fire TV Stick. The quicker video start of 0.2.1 is **not yet** confirmed there |
| Real Android phone to a Fire TV Stick | The phone found the TV once the TV had 0.2.2. Sharing the screen from it is **not yet** confirmed |
| Real Windows PC, Mac, Steam Deck and Raspberry Pi | **Not yet** |

## Build

### The TV and phone app

You need JDK 17 or newer, and the Android SDK with NDK 27.2.12479018 and CMake 3.22.1.

```bash
export ANDROID_HOME=~/Android/Sdk
```

```bash
third_party/build-openssl.sh
```

```bash
./gradlew :app:assembleTvRelease :app:assemblePhoneRelease
```

The APKs appear in `app/build/outputs/apk/`. They are signed with your computer's debug key, so they cannot replace a released version: uninstall that first. To use your own key, see `app/build.gradle.kts`.

### The desktop app

You need JDK 21, CMake, a C++ compiler (MinGW on Windows) and OpenSSL's headers. It is built on the system it is for.

```bash
scripts/build-native.sh
```

```bash
./gradlew :desktop:run
```

`scripts/package-desktop.sh` makes the installers.

### Tests

```bash
./gradlew :core:test :desktop:test :app:testTvReleaseUnitTest :app:testPhoneReleaseUnitTest
```

```bash
cmake -S native/test -B build/native-test && cmake --build build/native-test && ctest --test-dir build/native-test --output-on-failure
```

```bash
node core/src/webTest/cast.test.js "java -cp $(./gradlew -q :core:webDemoClasspath | tail -1) com.aircast.core.WebDemoKt"
```

The second needs Python with `cryptography`, and ffmpeg; the third needs Playwright and ffmpeg. GitHub runs all of them for every change.

### Release

1. Set `versionName` in `app/build.gradle.kts`, give that version a section in [CHANGELOG.md](CHANGELOG.md), and push.
2. On GitHub, open **Releases › Draft a new release**, type the tag `v` plus that version, such as `v0.3.0`, and publish. Leave the title and notes empty. Pushing the tag with git works too.

Work goes to the `dev` branch first, and to `main` once every check has passed there.

GitHub then tests everything, builds the apps for every system, attaches them, and writes the title and notes from the changelog. Every file name carries the version. It needs two repository secrets: `AIRCAST_KEYSTORE_BASE64` and `AIRCAST_KEYSTORE_PASSWORD`. Keep a copy of the key somewhere safe. Without it, installed apps can never be updated again.

### Where things are

- `core/`: what every version shares, in plain Kotlin: the cast connection, DLNA, access control, sync, and the browser pages
- `native/`: the bridge to the AirPlay library, and its tests with a simulated iPhone
- `app/`: the Android app. `src/tv` and `src/phone` hold what only one of them has
- `desktop/`: the app for Windows, macOS and Linux
- `scripts/`: building, packaging and release notes
- `assets/`: how the artwork is made
- `third_party/`: the AirPlay library and its dependencies, listed in `third_party/README.md`
- `docs/`: the website

## Licence

GNU General Public License v3, because AirCast builds on [UxPlay](https://github.com/FDH2/UxPlay). See [LICENSE](LICENSE) and [third_party/README.md](third_party/README.md).

AirCast is an independent project. AirPlay, iPhone, iPad and Mac are trademarks of Apple Inc.; Fire TV is a trademark of Amazon; Google Cast, Android TV and Google TV are trademarks of Google LLC; Windows, Steam Deck and Raspberry Pi belong to their owners. None of these companies made or endorsed it.
