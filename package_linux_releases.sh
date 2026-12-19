#!/bin/bash

set -e

if [ "$1" = "-f" ] || [ "$1" = "--force" ]; then
    force=1
    shift
else
    force=0
fi

# Prefer jetbrains JDK 25 if installed
JETBRAINS_JDK_LOCATION="/usr/lib/jvm/java-25-jetbrains"
if [ -x "$JETBRAINS_JDK_LOCATION/bin/java" ]; then
    echo "Using $JETBRAINS_JDK_LOCATION"
    export JAVA_HOME="$JETBRAINS_JDK_LOCATION"
fi

if [ ! -z "$1" ]; then
    app_version="$1"
else
    app_version=`date -u +%y.%m.%d`
fi

linux_root="composeApp/build/compose/binaries/main-release/linux-package-root"
appimage_root="composeApp/build/compose/binaries/main-release/appimage-root"
appimage_outfile="nowme-x86_64-$app_version.AppImage"
release_out="release/$app_version"

echo "Building Linux packages for $app_version"

# Clean build of common packaging files
./gradlew clean
./gradlew syncReleaseLinuxPackageRoot

if [ -d "$release_out" ]; then
    if ((force)); then
        rm -rf "$release_out"
    else
        echo "$release_out already exists!"
        exit 1
    fi
fi

mkdir -p "$release_out"

# Build native packages
VERSION="$app_version" nfpm package -f nfpm.yaml -p deb -t "$release_out"
VERSION="$app_version" nfpm package -f nfpm.yaml -p rpm -t "$release_out"
VERSION="$app_version" nfpm package -f nfpm.yaml -p archlinux -t "$release_out"

# AppImage specific files
rm -rf "$appimage_root"
cp -a "$linux_root" "$appimage_root"
install -Dm644 "$linux_root/usr/share/applications/nowme.desktop" "$appimage_root/nowme.desktop"
install -Dm644 "$linux_root/usr/share/icons/hicolor/192x192/apps/nowme.png" "$appimage_root/nowme.png"
printf '#!/bin/sh\nexec "$(dirname "$0")/opt/nowme/bin/nowme" "$@"\n' > "$appimage_root/AppRun"
chmod 755 "$appimage_root/AppRun"

# Build appimage
ARCH=x86_64 appimagetool "$appimage_root" "$release_out"/"$appimage_outfile"
