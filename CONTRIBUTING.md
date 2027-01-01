# Working on AirCast

How to build AirCast, test it and publish a version. To use the app, start with the [README](README.md).

**Contents:** [Where things are](#where-things-are) · [Build](#build) · [Tests](#tests) · [Release](#release) · [What has been tested](#what-has-been-tested)

## Where things are

- `core/`: what every version shares, in plain Kotlin: the cast connection, DLNA, access control, sync, and the browser pages
- `native/`: the bridge to the AirPlay library, and its tests with a simulated iPhone
- `app/`: the Android app. `src/tv` and `src/phone` hold what only one of them has
- `desktop/`: the app for Windows, macOS and Linux
- `scripts/`: building, packaging, release notes, and `check-dependencies.py`, which looks up known security problems in the libraries. GitHub runs it every week
- `assets/`: how the artwork is made
- `third_party/`: the AirPlay library and its dependencies, listed in `third_party/README.md`
- `docs/`: the website. `node assets/house.js` draws the house into it, and `node assets/banner.js` then redraws the README's pictures. What the TVs show comes from `node assets/scenes.js <folder>`, then `python3 assets/silver.py <folder>`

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

## Tests

```bash
./gradlew :core:test :desktop:test :app:testTvReleaseUnitTest :app:testPhoneReleaseUnitTest
```

```bash
cmake -S native/test -B build/native-test && cmake --build build/native-test && ctest --test-dir build/native-test --output-on-failure
```

```bash
node core/src/webTest/cast.test.js "java -cp $(./gradlew -q :core:webDemoClasspath | tail -1) com.aircast.core.WebDemoKt"
```

The second needs Python with `cryptography`, and ffmpeg; the third needs Playwright and ffmpeg. On a pull request, GitHub runs the ones that the change can affect: `scripts/ci-scope.sh` decides by the names of the changed files, and a file it does not know starts everything. The website and texts start none. A release always runs all of them, on every system.

## Release

1. Set `versionName` in `app/build.gradle.kts`, give that version a section in [CHANGELOG.md](CHANGELOG.md), and push.
2. In `docs/index.html`, raise the version in the download links to the last one that is **already published**. The page finds newer files by itself, but browsers without JavaScript, such as Downloader on Fire TV, may use these links.
3. On GitHub, open **Releases › Draft a new release**, type the tag `v` plus that version, such as `v0.3.0`, and publish. Leave the title and notes empty. Pushing the tag with git works too.

Work goes to a branch and a pull request first, and to `main` once its checks have passed.

GitHub then writes the title and notes from the changelog, and adds each app as soon as its own checks have passed. A computer app that waits for a free machine does not hold back the others. Every file name carries the version. It needs two repository secrets: `AIRCAST_KEYSTORE_BASE64` and `AIRCAST_KEYSTORE_PASSWORD`. Keep a copy of the key somewhere safe. Without it, installed apps can never be updated again.

## What has been tested

| Part | How |
|---|---|
| AirPlay mirroring and sound | Against a simulated iPhone: every picture and sound packet arrives intact, also when the network loses every tenth piece of sound |
| AirPlay pairing and access | Attacks that try to skip the PIN or crash the app, and fuzzing with memory checks |
| Browser sharing | In real Chromium against the real receiver code, with picture, sound and PIN |
| Connecting and leaving | A simulated iPhone connects 20 times and leaves in five ways, half of the time coming straight back |
| DLNA, access control, recording layout, sync | Unit tests |
| Windows, Mac, Linux and Raspberry Pi | Built, tested and started on each system by GitHub, including a recording. The Windows installer installs, updates and uninstalls there, and the portable zip keeps its settings in its folder. Both replace themselves the way the update button does, and the portable version stays whole when that fails. The download before it has been tried only in parts On Linux, a simulated iPhone's picture and sound were played too |
| Scanning a code | The codes that TV and computer draw are read back, also noisy, dim, turned and light on dark. With a real camera: **not yet** |
| Problem report | What is private is taken out: names, addresses, links, codes and ids |
| Every screen of the app, on TV and phone | Rendered and driven with a simulated remote |
| The whole app on an emulated Android 11 TV | A simulated iPhone was approved with the remote, and its picture and sound played; an older version found, downloaded and installed an update |
| Real iPhone 15 Pro Max to a Fire TV Stick and an Android TV | Picture and sound work well with 0.2.0 on the Fire TV Stick. The quicker video start of 0.2.1 is **not yet** confirmed there |
| Real Galaxy S23 FE to a Fire TV Stick | Picture and sound work with 0.3.2 |
| Real Windows PC, Mac, Steam Deck and Raspberry Pi | **Not yet** |
