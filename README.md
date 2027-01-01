<p align="center"><a href="https://jackpison.github.io/AirCast/"><img src="docs/icon.svg" width="112" alt="AirCast logo"></a></p>

<h1 align="center">AirCast</h1>

<p align="center"><b>Turn the TV you already have into a wireless screen for every phone and laptop at home.</b><br>Free and open source. No account, no ads, no paid version.</p>

<p align="center">
  <a href="https://jackpison.github.io/AirCast/#tv"><img src="docs/img/button-tv.png" width="200" alt="Download for TV"></a><a href="https://jackpison.github.io/AirCast/#android"><img src="docs/img/button-android.png" width="239" alt="Download for Android"></a>
  <br>
  <a href="https://jackpison.github.io/AirCast/#windows"><img src="docs/img/button-windows.png" width="142" alt="Windows"></a><a href="https://jackpison.github.io/AirCast/#mac"><img src="docs/img/button-mac.png" width="103" alt="Mac"></a><a href="https://jackpison.github.io/AirCast/#linux"><img src="docs/img/button-linux.png" width="112" alt="Linux"></a><a href="https://jackpison.github.io/AirCast/#linux"><img src="docs/img/button-steam-deck.png" width="163" alt="Steam Deck"></a><a href="https://jackpison.github.io/AirCast/#raspberry-pi"><img src="docs/img/button-raspberry-pi.png" width="169" alt="Raspberry Pi"></a>
</p>

<p align="center"><a href="https://jackpison.github.io/AirCast/">Website</a> · <a href="#install">How to install</a> · <a href="#questions">Questions</a> · <a href="CONTRIBUTING.md">Build it yourself</a> · <a href="https://github.com/sponsors/Jackpison">Sponsor</a></p>

<p align="center">
  <a href="../../releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Jackpison/AirCast?label=release&color=F5B70A&labelColor=1C1C1C"></a>
  <a href="../../releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/Jackpison/AirCast/total?label=downloads&color=F5B70A&labelColor=1C1C1C"></a>
  <a href="../../actions/workflows/ci.yml"><img alt="Tests" src="https://img.shields.io/github/actions/workflow/status/Jackpison/AirCast/ci.yml?branch=main&label=tests&labelColor=1C1C1C"></a>
</p>

<a href="https://jackpison.github.io/AirCast/"><img src="docs/img/banner.jpg" alt="Your phone, on every TV at home. A house cut open: in the living room and bedroom a phone is on the TV, and at a desk a laptop is."></a>

## Three ways to share, one TV

Open AirCast on the big screen, keep both devices on the same Wi-Fi, and pick the TV by its name.

<table>
  <tr>
    <th align="left" width="33%">iPhone, iPad, Mac</th>
    <th align="left" width="33%">Android</th>
    <th align="left" width="33%">Windows, Chromebook, Linux</th>
  </tr>
  <tr>
    <td><img src="docs/img/room-iphone.jpg" alt="On the sofa, an iPhone sends its picture to the TV"></td>
    <td><img src="docs/img/room-android.jpg" alt="In bed, an Android phone sends its picture to the TV"></td>
    <td><img src="docs/img/room-laptop.jpg" alt="At a desk, a laptop sends its picture to the TV above it"></td>
  </tr>
  <tr>
    <td valign="top">Control Centre › <b>Screen Mirroring</b> › your TV<br><br><i>Nothing to install</i></td>
    <td valign="top">Open AirCast and choose the TV, or <b>scan its code</b><br><br><i>With <a href="#download">the Android app</a></i></td>
    <td valign="top">Open the TV's address in Chrome or Edge › <b>Share screen</b><br><br><i>Nothing to install</i></td>
  </tr>
</table>

VLC, BubbleUPnP and other DLNA apps can send to it too. The TV also plays films from Plex, Jellyfin or a NAS by itself: open **Media**.

## Everybody at once

![One TV shows four screens: a sunset from an iPhone, a racing game from an Android phone, a beach from a laptop and northern lights from a tablet](docs/img/four.jpg)

Up to four screens fit together by their shape. Press OK on the remote to choose whose sound plays. One of them can be an Apple device that mirrors.

## What else it does

<table>
  <tr>
    <td width="50%"><img src="docs/img/ask.webp" alt="The TV asks whether Sam's phone may connect"></td>
    <td width="50%"><img src="docs/img/scan.webp" alt="The TV shows a code for the Android app to scan"></td>
  </tr>
  <tr>
    <td valign="top"><b>You say who gets in.</b> Allow a device once with the remote, ask for a PIN, or let everyone at home in.</td>
    <td valign="top"><b>Scan to connect.</b> Point the Android app at the TV. Later, one tap in quick settings is enough.</td>
  </tr>
  <tr>
    <td><img src="docs/img/media.webp" alt="Videos, music and photos on the TV"></td>
    <td><img src="docs/img/computer.webp" alt="AirCast on a computer"></td>
  </tr>
  <tr>
    <td valign="top"><b>Plays your films, music and photos</b> from the TV or a server at home, with subtitles.</td>
    <td valign="top"><b>Turns a computer into the big screen</b> as well, on Windows, Mac, Linux, Steam Deck and Raspberry Pi.</td>
  </tr>
</table>

- **4K by itself** when the TV, the Wi-Fi and the sending device can all do it. Otherwise 1080p. [More](#when-do-i-get-4k)
- **Record** any mirrored screen, and copy it to a phone or computer through the browser
- **Second TV:** send the picture on to another TV that runs AirCast
- **Fits the picture:** rotate, fill the screen, mute, and set the delay for games or weak Wi-Fi
- **Always ready:** waits in the background and starts with the TV
- **Updates itself** on the TV, Android and Windows, when you say so

The second TV, media servers and subtitles are only in the TV app.

## New in 0.4.0

- **A name you recognise:** your TV calls itself AirCast and a number, such as AirCast-4821, instead of only “Fire TV”. A name you chose stays.
- **A fix for frozen photos:** an Android phone's picture should no longer stop on a photo, or after turning the phone. The same goes for a second TV.
- **iPhones reconnect cleanly:** connecting again quickly no longer leaves the screen black.
- **The TV tells you what it missed:** if a phone could not get through while another app was open, the TV says so, and how to change that.
- **What is new, on the TV:** after an update, AirCast shows you what changed.
- **Help in one scan:** if something is not working, scan a code on the TV, and the problem report opens on your phone, ready to send.
- **Smoother everywhere:** questions, pop-ups and the player's controls fade and slide.
- **Windows and Linux update too:** AirCast installs new versions on Windows itself. On Linux, AppImageUpdate and Gear Lever can do it.

## Download

Use the buttons at the top, or take a file from the [latest release](../../releases/latest).

<details>
<summary><b>Which file is for which device?</b></summary>

| Device | File |
|---|---|
| **Fire TV** with Fire OS 6 or newer | `AirCast-X.Y.Z-TV.apk` |
| **Android TV, Google TV** with Android 7.1 or newer | `AirCast-X.Y.Z-TV.apk` |
| **Android phone or tablet**, to share its screen | `AirCast-X.Y.Z-Android.apk` |
| **Windows** 10 or 11 | `AirCast-X.Y.Z-Windows-setup.exe`, or portable `-Windows-portable.zip` |
| **Mac** | `AirCast-X.Y.Z-macOS-AppleSilicon.dmg` or `-macOS-Intel.dmg` |
| **Linux, Steam Deck** | `AirCast-X.Y.Z-Linux.AppImage` or `-Linux.deb` |
| **Raspberry Pi** 4 and 5, 64-bit | `AirCast-X.Y.Z-RaspberryPi.deb` |

</details>

<details>
<summary>Smaller TV files, for one kind of processor</summary>

`TV.apk` runs on every supported TV. `TV-arm32.apk` (most Fire TV Sticks), `TV-arm64.apk`, `TV-x86.apk` and `TV-x86_64.apk` are the same app for one processor each, and about a third of the size.

</details>

**It does not run on** Fire TV Sticks with Vega OS, Samsung, LG or Roku TVs, or Apple TV. Connect a computer or an Android TV box to those.

## Install

### On a Fire TV Stick

1. Open **Settings › My Fire TV › About** and press OK on the device name seven times. **Developer options** appears one page back.
2. Install **Downloader** from the Appstore, then allow it under **Developer options › Install unknown apps**.
3. In Downloader, open `jackpison.github.io/AirCast`, choose **Download for TV**, then **Install**.

On **Android TV and Google TV** the steps are the same, with Downloader from the Play Store.

<details>
<summary><b>On an Android phone</b></summary>

Install `AirCast-X.Y.Z-Android.apk`. It does not come from the Play Store, so **Google Play Protect** may warn about it or stop it, because it does not know the app and the app can capture the screen. The phone app asks for no permission it does not need: it cannot start by itself or draw over other apps, it uses the camera only while you scan a code, and Android asks you before each update is installed. If you trust the file, choose **More details › Install anyway**.

</details>

<details>
<summary><b>On Windows, Mac, Linux or Raspberry Pi</b></summary>

The packages come from this repository's own build, but are not signed with a paid certificate.

- **Windows installer:** choose *Only for me* (no administrator needed) or everyone on the computer. A new version installs over the old one and keeps your settings.
- **Windows portable:** unzip it anywhere, even on a USB stick, and open `AirCast.exe`. Settings stay in its `Data` folder.
- **Windows, either one:** at the blue warning, choose **More info › Run anyway**. When Windows asks, allow AirCast on private networks, or no device can find it.
- **Mac:** open the file and drag AirCast to Applications. Open it once, then allow it under **System Settings › Privacy & Security › Open Anyway**. Allow it to find devices on the local network. If your Mac's own AirPlay Receiver is on, both names appear on the iPhone.
- **Linux and Steam Deck:** make the AppImage executable, then open it. On the Steam Deck, use desktop mode.
- **Raspberry Pi and Debian:** `sudo apt install ./AirCast-*.deb`

If a firewall is on, open TCP ports 7000, 8080 and 8444 and the UDP ports for discovery (1900 and 5353) for your home network. AirPlay also uses other UDP and TCP ports, chosen each time.

</details>

<details>
<summary><b>On a TV, from a computer</b></summary>

Turn on **ADB debugging** in the TV's Developer options, then run these with your TV's address.

```bash
adb connect 192.168.1.20
```

```bash
adb install AirCast-*-TV.apk
```

</details>

## Updates

On TVs and phones, AirCast looks for a new version once a day while it is open, and shows it on its first page and under Updates (on phones, in Settings). The first time, Android asks you to allow AirCast to install apps. You can also check under **Settings › Updates**, or switch the daily check off there.

The AppImage for Linux and Steam Deck can be updated with AppImageUpdate or Gear Lever, from version 0.4.0 on. On Windows, AirCast offers a new version on its first page and installs it there, from version 0.4.0 on. Other computer versions are downloaded again.

An update is installed only if it matches the checksum on GitHub. On TVs and phones, it must also be signed with the same key as the app you have.

## Questions

<details>
<summary><b>Why is AirCast not under the Google Cast button?</b></summary>

Google's apps list only devices with a certificate from Google. Share from the AirCast app on the phone instead. DLNA apps work without it.

</details>

<details>
<summary><b>Why is Netflix black?</b></summary>

Netflix and similar apps block screen capture, so every mirroring app shows a black picture. Use their own app on the TV.

</details>

<details>
<summary><b>My iPhone asks for an AirPlay password</b></summary>

AirCast has no password. Up to version 0.3.1, iPhones asked for one when the TV had turned them away. Update to 0.3.2, connect again, and choose **Allow** on the TV.

If it still asks, you may have picked the AirPlay that is built into some TVs. Give AirCast its own name under **Settings › General › TV name**, and choose that one.

If you set **New devices** to **PIN**, enter the PIN that the TV shows.

</details>

<details>
<summary><b>My phone does not find the TV</b></summary>

Check that both are on the same Wi-Fi, and that AirCast is open on the TV. Then scan the code under **Help › Android phone**, or type the address from the TV's home page. Guest networks often keep devices apart.

</details>

<details>
<summary><b>Why does the browser warn about the certificate?</b></summary>

The TV makes its own certificate, so no public authority can vouch for it. Choose **Advanced**, then **Proceed**.

</details>

<details>
<summary><b>Can it open by itself over other apps?</b></summary>

AirCast shows incoming screens whenever it is open. To let it also appear over other apps, Android wants one more permission, which Fire TV has no menu for:

```bash
adb shell appops set io.github.jackpison.aircast SYSTEM_ALERT_WINDOW allow
```

On Android TV and Google TV, use **Settings › General › Open by itself over other apps** in AirCast instead.

</details>

### When do I get 4K?

| From | What decides |
|---|---|
| iPhone, iPad, Mac | Newer devices send HEVC above 1080p when the TV offers it. AirCast offers 4K on a 4K TV with an HEVC chip and a link of 200 Mbps or more. You can also choose the resolution yourself. A mirrored phone is never sharper than its own screen |
| Android phone | **Share › Picture quality**, up to what the phone can encode |
| Browser | **4K** under Picture on the page |
| Videos sent as a link, DLNA and media servers | The video itself. They are not reduced |

### Known limits

- **One Apple device at a time.** Other senders can share alongside it.
- **No Miracast.** Android does not let ordinary apps receive it.
- **AirPlay can break.** The support comes from reverse engineering by the open-source community, so an Apple update could stop it until AirCast is updated.
- **It is young.** iPhone to Fire TV and Android TV is tested on real devices. Much of the rest is tested on simulated ones. See [what has been tested](CONTRIBUTING.md#what-has-been-tested).

Something else? [Ask here](../../issues). In the app, **Help › Something is not working** makes a report you can attach. On a TV, scan the code there with your phone. Names, addresses, links and codes are taken out of it.

## Privacy and security

- New devices need your approval, or a PIN. Choose the PIN if people you don't know use your network: approval goes by the identity a device claims, which someone on the same network could copy.
- Screens from the AirCast app and browsers travel encrypted. DLNA does not encrypt; that is how DLNA works.
- Web pages you visit cannot control the TV, and links from other devices cannot reach files on it.
- AirCast collects nothing. The only internet address it contacts by itself is GitHub, for updates.
- Every change is tested against a simulated iPhone, a set of pairing attacks, and thousands of damaged requests, with memory checking on.

## Licence

GNU General Public License v3, because AirCast builds on [UxPlay](https://github.com/FDH2/UxPlay). See [LICENSE](LICENSE) and [third_party/README.md](third_party/README.md).

AirCast is an independent project. AirPlay, iPhone, iPad and Mac are trademarks of Apple Inc.; Fire TV is a trademark of Amazon; Google Cast, Android TV and Google TV are trademarks of Google LLC; Windows, Steam Deck and Raspberry Pi belong to their owners. None of these companies made or endorsed it.
