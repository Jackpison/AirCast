# Changelog

Newest first. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/): the last number for fixes, the middle one for new features.

When a version is tagged, its section here becomes the notes of the GitHub release and "What's new" on the TV.

## [0.4.2] - 2027-01-02

### Fixed

- **Android phones: a frozen picture starts again by itself.** If the phone's video encoder stops giving pictures, AirCast now notices within about seven seconds and replaces it. Before, only sharing again helped.
- **Turning an Android phone.** The TV now starts its video decoder afresh for the new shape right away, because some TVs froze there.

### Changed

- **Help when the picture stutters.** Help › Something is not working now says how good this device's own connection is, and that 30 pictures a second are steadier on weak Wi-Fi.
- **Finer icons** in the menu and on the home screen: rounder shapes, thinner lines, and clearer pictures for Features, Media and Help.
- **Tidier settings.** Picture & sound is sorted into picture, smoothness and sound, Game mode is there too, and every setting has the same name everywhere. Turning Game mode off brings back the delay you had before.
- **Reset settings**, under Settings › General. Names, security and recordings stay.

## [0.4.1] - 2027-01-01

### Added

- **Make this TV visible again.** If the TV is missing from the list on a phone, this button under Help › Something is not working starts AirCast's receivers afresh, without restarting the TV.
- **A note when the edges are cut off.** With "Fill the screen" turned on, the TV now explains why parts of the picture are missing and how to see everything.
- **Frame rate.** Under Settings › Picture & sound, choose 30 instead of 60 pictures a second. That needs less data, so sharing is steadier on weak Wi-Fi. iPhones, Android phones and browsers are all asked for it, and the computer app has the setting too.

### Changed

- **A new menu on the TV.** Every entry says what is inside, such as how many recordings there are. Help, Updates and Settings stand together at the bottom. Its pictures are bold, in white and gold.
- **A clearer home screen on the TV.** Larger cards, bold pictures, a clock, and a meter that shows how good the Wi-Fi is.
- **Updates have a place of their own in the menu.** A gold dot shows when a new version is available.

### Fixed

- **The TV should no longer vanish from the iPhone's list.** AirCast announced AirPlay only once, when it started, and some routers forget that after a while. It now repeats it every minute, and a connection that breaks off at the wrong moment can no longer stop AirPlay until a restart.
- **Connecting again after disconnecting.** The TV let its Wi-Fi go back to saving power as soon as a screen ended, and some TVs could then not be reached until they were restarted. It now stays awake while AirCast receives.
- **Scanning the code or typing the address tries harder.** The phone wakes the TV and looks for it nearby before it gives up, offers it under its new address if it has moved, and blames the router only when nothing else on the Wi-Fi answers.
- **Updates say what they are waiting for.** A Fire TV Stick can need a minute to install one, which looked as if it was stuck. AirCast now says so. If Android's question was closed without an answer, you can try again after three minutes, without restarting AirCast.

### Security

- **A faulty message can no longer close AirCast.** Any device on the same Wi-Fi could send one, even before the TV had asked about it. It now ends only its own connection.
- **Newer libraries.** OpenSSL 3.5.10 in every version, and FFmpeg 8.1.2 and JSON-java 20261213 in the computer app, with the security fixes of the past months.

## [0.4.0] - 2027-01-01

### Added

- **Linux and Steam Deck: the AppImage can be updated** with AppImageUpdate, Gear Lever and similar apps, which download only what changed. This works from this version on, so download it by hand once more.
- **Windows: AirCast installs new versions itself**, for the installed and the portable version. This also starts with this version, so download it by hand once more.
- **A problem report in one scan.** Help › Something is not working shows a code. Scan it with a phone, and the report opens there, ready to copy or to send to GitHub. Nothing is sent before you press the button. The code works only while that page is open on the TV.
- **AirCast tells you what an update brought.** After an update, the first page has a line that opens the most important changes.
- **The TV says so when it missed someone.** If a device wants to connect while another app is open and AirCast may not come up by itself, a short message appears, and the home page explains how to allow it.

### Changed

- **A TV now introduces itself as "AirCast-" and a number**, such as AirCast-4821, instead of only "Fire TV". That is easy to recognise on an iPhone, and tells two TVs apart. A name you chose yourself stays as it is.
- Smoother: questions, pop-ups, the player's controls and messages now fade and slide instead of jumping.

### Fixed

- **Sharing an Android phone: the picture should no longer freeze** on the TV when the phone shows something that does not move, such as a photo, or after turning the phone. The same goes for a picture sent on to a second TV.
- **iPhone: no more black screen when connecting again quickly.** If the TV's video chip is still busy with the connection before, AirCast now waits for it and keeps the first picture. If a picture is lost for good, the connection ends with a message instead of staying black.
- A screen that arrived while AirCast could not open by itself now appears as soon as AirCast is opened.
- Starting to rotate, record or send to a second TV could leave the screen black if the picture changed at the same moment.
- A new version stays on the home page until it is installed. Before, the notice was gone after restarting AirCast, or when the update did not work. It now says "Update available", and why an update failed.
- Help › Opening by itself on Fire TV named the wrong app in its command, so the command had no effect.

## [0.3.2] - 2026-12-29

### Fixed

- **An iPhone no longer asks for an "AirPlay Password" after the TV turned it away.** AirCast has no password, so there was nothing to enter. This happened after choosing Deny, or while another device was sharing.

### Changed

- The TV now says why a device could not connect, and when it can try again.

## [0.3.1] - 2026-12-29

### Changed

- **Remove the old AirCast from the TV and the phone before you install this one.** Android knows the app by a new name, `io.github.jackpison.aircast`, so it cannot update the old app and would install a second one next to it. The old name was in use by somebody else already, and Google registers only names that are new. Settings start afresh, and the TV asks once more about your devices. Computers are not affected.

## [0.3.0] - 2026-12-29

### Added

- **Scan to connect.** Choose Android phone on the TV, then "Scan the code on the TV" in the phone app. No searching and no address to type. The phone's own camera works too: the page it opens has a button for the app.
- **One tap to share.** A button for Android's quick settings connects to the last TV, also when its address has changed. The Share page has the last TV at the top.
- **Problem report.** Help › Something is not working makes a text with versions, settings and recent messages. Names, addresses, links and codes are taken out before anyone sees it.
- **AirCast for Mac,** with an Apple chip or an Intel chip.

### Fixed

- **Android phones keep finding the TV.** The part of the TV app that answers them could go quiet after a while or right after the TV started, until AirCast was opened anew. It now repairs itself, also on computers. iPhones look in another way and were not affected.
- When the TV loses its power or its Wi-Fi, the phone, the browser page and a second TV notice within half a minute. They could go on "sharing" for a long time.
- Pressing Rotate twice quickly, or Rotate and Record, could leave a black picture. Ending a screen just as its phone hung up could make the TV count its free places wrongly.
- The PIN stays on the TV for as long as the phone waits for it. It went away after half that time.
- A slow media server could show its list in a folder that was opened after it.
- Computers show screens from browsers that have no H.264, such as Chromium on Linux.

### Security

- A phone calls itself by another name towards every TV. A false TV on the same network could otherwise have learned the name and used it to get into the real one. TVs and computers ask once more about phones they already know.
- A device that was let in could crash AirCast with one empty AirPlay message, and faulty pairing messages used up a little memory each time. Both are fixed, and every change is now tested for lost memory too.
- "Wants to connect" ignores the remote for its first moment, so that a press meant for something else cannot allow a stranger.

## [0.2.2] - 2026-12-29

### Changed

- The phone app looks for the TV in four ways at once, also the way an iPhone does, and for longer. When it finds none, it says why.
- The phone app installs its updates itself, instead of opening the download page.
- Settings has six clear sections: General, Connections, Security, Picture & sound, Recording and Updates. Each shows what is set, and rarely needed options are under Advanced.
- Updates always shows what is new in your version.
- Clearer download names: `Android.apk` for phones, and `TV-arm32.apk` next to `TV-arm64.apk`. The release page now lists the right file for each device, and what AirCast does not run on.

### Fixed

- The Fire TV tile is one clean picture. Fire TV squeezes the icons of apps from outside its store into a square on silver, so it now gets a logo made for that. Android TV keeps its own tile.
- The TV address can be typed as the TV shows it: ":8080" is already there, as many number pads have no colon.
- A wrong or unreachable address is explained before Android asks to share the screen.

## [0.2.1] - 2026-12-29

### Changed

- A new logo, a folded A in white and gold, on every app, the Fire TV tile, the installer and the website. The opening animation unfolds it.
- A calmer, tidier design on TVs, phones and computers. Settings and lists are grouped, every icon belongs to one set, and gold marks only what is chosen or switched on.
- Media opens with large cards for videos, music and photos. Help does the same for each kind of device.
- Empty pages say what to do next, and the phone shows when it is looking for a TV.
- The phone app has four tabs instead of six. Features and Help are in Settings, which opens as a short list.
- Typing the TV's address starts with the numbers of your own network, on a number pad, with Connect in view above the keyboard.

### Fixed

- The PIN stands in the middle of the screen, and the rest is dimmed.
- The Fire TV home screen shows AirCast as a full tile, not as a small icon on grey.
- The phone app now finds the TV on routers that block the usual way of searching, and while a VPN is on. When nothing answers, it looks through the home network itself.
- Less lag when a video starts: the TV no longer holds back pictures from an iPhone in case they come out of order.
- The moving banner stops as soon as a device connects, so that a small TV stick has its video chip free for the picture.
- The first moment of sound is no longer cut off after a silence.
- Videos sent as a link, such as YouTube, start after half a second of loading instead of a full second.

## [0.2.0] - 2026-12-29

If you have 0.1.0, install this version by hand once. From here on, the TV app updates itself.

### Added

- **AirCast for computers:** Windows, Linux, Steam Deck, and Raspberry Pi 4 and 5 can now receive too, record what they show, and play your own files.
- Windows gets an installer, for you alone or for everyone on the computer, and a portable zip that keeps its settings in its own folder.
- A separate phone app, which asks for far fewer permissions than the TV app.
- A labelled side menu on the TV, with new Features and Recordings pages, so nothing is hidden.
- A short opening animation, which Settings › Running can switch off.
- Smaller TV downloads for ARM, ARM64, x86 and x86_64.

### Changed

- A new look in black and gold, with a new logo and a moving banner of light.
- The home page shows recent devices and how well the TV is set up.
- The app fills its whole tile on the Fire TV home screen.
- A new iPhone connects right away while the TV asks for permission. Before, it could give up waiting.
- Refusing a device by accident blocks it for seconds instead of a minute.
- The browser page offers sound for shared windows too, in browsers that can do it.

### Fixed

- **No sound from any device.** Sound from iPhones, Android phones and browsers never started on the TV.
- **Connecting or disconnecting could take several tries.** An ended screen could stay open or come back, and a quick reconnect could be cut off.
- AirPlay starts by itself when the network is not ready at first, or when another program uses its port.
- One piece of sound lost on weak Wi-Fi could silence an iPhone for almost three seconds. Now it is hardly heard.
- Sound and picture from an iPhone now play at the same moment.
- Sound works on TVs whose own decoder does not know the format iPhones use.
- On Android TV, sharing from a browser no longer collides with Google's own Cast service. The browser asks about the certificate only once.
- "What's new" on the TV shows plain text, without formatting symbols or install steps.

## [0.1.0] - 2026-12-29

The first release. AirCast turns a Fire TV Stick, Android TV or Google TV into a wireless screen for your phone and computer.

### Added

- Screen mirroring from iPhone, iPad and Mac, with nothing to install on them.
- Screen sharing from an Android phone with this same app, and from Windows, Chromebook and Linux in Chrome or Edge.
- Videos, music and photos from DLNA apps and media servers.
- Up to four screens at once, screen recording, and sending the picture on to a second TV.
- 4K when the TV, network and sending device support it, otherwise 1080p.
- Access control: approve each device, ask for a PIN, or allow everyone.
- Updates from inside the app.
