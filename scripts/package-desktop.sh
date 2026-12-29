#!/usr/bin/env bash
# Packages the desktop app for the system it runs on, into build/packages. Java comes along, so nobody has to install it.
#   Windows  an installer and a portable folder     needs WiX 3 (GitHub's Windows machines have it)
#   macOS    a disk image
#   Linux    an AppImage and a .deb                 needs squashfs-tools and fakeroot; on ARM only the .deb, for the Raspberry Pi
# Needs JAVA_HOME with a JDK 21. Run scripts/build-native.sh first.
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
out=build/packages; work=build/packaging
rm -rf "$out" "$work"; mkdir -p "$out" "$work"
jpackage="$JAVA_HOME/bin/jpackage"

./gradlew --quiet :desktop:installDist
jars=desktop/build/install/desktop/lib
common=(--name AirCast --vendor AirCast --description "Shows your phone's screen on this computer" --copyright "GNU GPL v3")
app=(--input "$jars" --main-jar desktop.jar --main-class com.aircast.desktop.MainKt --java-options -Djava.awt.headless=true --java-options -Xmx768m
     --add-modules java.base,java.desktop,java.logging,java.xml,jdk.unsupported,jdk.crypto.ec
     --jlink-options "--strip-debug --no-header-files --no-man-pages --compress=zip-6")

case "$(uname -s)" in
  MINGW* | MSYS*)
    icon=desktop/icons/aircast.ico
    "$jpackage" --type app-image --dest "$work" --app-version "$version" --icon "$icon" "${common[@]}" "${app[@]}"
    "$work/AirCast/AirCast.exe" --self-test
    "$jpackage" --type msi --dest "$out" --app-image "$work/AirCast" --app-version "$version" "${common[@]}" --license-file LICENSE \
      --win-menu --win-shortcut --win-per-user-install --win-dir-chooser --win-upgrade-uuid 6b1d6a0e-6c0f-4d5e-9d53-3f0c5a8a2d11
    mv "$out"/AirCast-*.msi "$out/AirCast-$version-Windows.msi"
    (cd "$work" && 7z a -bso0 -tzip "../packages/AirCast-$version-Windows-portable.zip" AirCast)
    ;;
  Darwin)
    # Apple wants a version that starts with 1 or more here. The one people see is put in afterwards.
    "$jpackage" --type app-image --dest "$work" --app-version "1.${version#*.}" --icon desktop/icons/aircast.icns --mac-package-identifier io.github.jackpison.aircast \
      --java-options -XstartOnFirstThread "${common[@]}" "${app[@]}"
    plist="$work/AirCast.app/Contents/Info.plist"
    /usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $version" -c "Set :CFBundleVersion $version" \
      -c "Add :NSLocalNetworkUsageDescription string Phones and computers at home connect to AirCast over your network." "$plist"
    codesign --force --deep --sign - "$work/AirCast.app" # not from a paid Apple account, but Apple chips refuse apps without any
    "$work/AirCast.app/Contents/MacOS/AirCast" --self-test
    mkdir "$work/disk"; mv "$work/AirCast.app" "$work/disk/"; ln -s /Applications "$work/disk/Applications"
    chip=Intel; [ "$(uname -m)" = arm64 ] && chip=AppleSilicon
    hdiutil create -quiet -volname AirCast -srcfolder "$work/disk" -format UDZO "$out/AirCast-$version-macOS-$chip.dmg"
    ;;
  Linux)
    icon=desktop/icons/aircast.png
    "$jpackage" --type app-image --dest "$work" --app-version "$version" --icon "$icon" "${common[@]}" "${app[@]}"
    "$work/AirCast/bin/AirCast" --self-test
    machine=$(uname -m); label=Linux; [ "$machine" = aarch64 ] && label=RaspberryPi
    "$jpackage" --type deb --dest "$out" --app-image "$work/AirCast" --app-version "$version" "${common[@]}" --icon "$icon" \
      --linux-package-name aircast --linux-shortcut --linux-menu-group AudioVideo --linux-app-category video --linux-deb-maintainer noreply@users.noreply.github.com
    mv "$out"/*.deb "$out/AirCast-$version-$label.deb"
    if [ "$machine" = x86_64 ]; then
      # An AppImage is a small starter program followed by a compressed file system.
      curl -fsSL -o "$work/runtime" https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64
      echo "2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d  $work/runtime" | sha256sum -c --quiet -
      cp "$icon" "$work/AirCast/aircast.png"; ln -s aircast.png "$work/AirCast/.DirIcon"; ln -s bin/AirCast "$work/AirCast/AppRun"
      printf '[Desktop Entry]\nType=Application\nName=AirCast\nComment=Shows your phone on this computer\nExec=AirCast\nIcon=aircast\nCategories=AudioVideo;Video;\nStartupWMClass=aircast\n' > "$work/AirCast/aircast.desktop"
      mksquashfs "$work/AirCast" "$work/files" -quiet -no-progress -root-owned -noappend -comp zstd
      cat "$work/runtime" "$work/files" > "$out/AirCast-$version-Linux.AppImage"
      chmod +x "$out/AirCast-$version-Linux.AppImage"
      APPIMAGE_EXTRACT_AND_RUN=1 "$out/AirCast-$version-Linux.AppImage" --self-test
    fi
    ;;
esac
ls -l "$out"
