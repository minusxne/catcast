#!/bin/sh
# Builds everything a release consists of into dist/: a .deb, a portable Linux archive and the APK.
# Needs a full JDK 17+ (JAVA_HOME), dpkg-deb and, for the APK, the Android SDK.
set -eu
cd "$(dirname "$0")"
version=$(sed -n 's/^catcast.version=//p' gradle.properties)
built=desktop/build/compose/binaries/main/app/catcast

./gradlew --console=plain -q :desktop:createDistributable :android:assembleRelease
rm -rf dist
mkdir dist

# --- archive: unpack anywhere and run app/bin/catcast, or ./install.sh
portable="dist/catcast-$version"
mkdir "$portable"
cp -r "$built" "$portable/app"
cp install.sh LICENSE assets/catcast.svg assets/catcast.desktop "$portable/"
tar -C dist --owner=0 --group=0 -czf "dist/catcast-$version-linux-x86_64.tar.gz" "catcast-$version"
rm -r "$portable"

# --- .deb, by hand: jpackage names the desktop entry its own way, and the Stremio switch needs catcast.desktop
root=dist/deb
mkdir -p "$root/DEBIAN" "$root/opt" "$root/usr/bin" "$root/usr/share/applications" "$root/usr/share/icons/hicolor/scalable/apps" "$root/usr/share/doc/catcast"
cp -r "$built" "$root/opt/catcast"
ln -s /opt/catcast/bin/catcast "$root/usr/bin/catcast"
cp assets/catcast.desktop "$root/usr/share/applications/"
cp assets/catcast.svg "$root/usr/share/icons/hicolor/scalable/apps/"
cp LICENSE "$root/usr/share/doc/catcast/copyright"
cat > "$root/DEBIAN/control" <<EOF
Package: catcast
Version: $version
Architecture: amd64
Maintainer: minusone <74992183+minusxne@users.noreply.github.com>
Installed-Size: $(du -sk "$root/opt" | cut -f1)
Section: video
Priority: optional
Homepage: https://github.com/minusxne/catcast
Depends: libc6, libstdc++6, libasound2 | libasound2t64, libfontconfig1, libfreetype6, libgl1, libx11-6, libxext6, libxi6, libxrender1, libxtst6
Recommends: ffmpeg, libglib2.0-bin
Description: Cast to and control a Chromecast
 Casts YouTube, SoundCloud, Stremio streams and local files to a Chromecast and
 controls it, without Google Home. Formats the Chromecast can't play are
 converted on the way when ffmpeg is installed.
EOF
chmod -R u=rwX,go=rX "$root"
dpkg-deb --root-owner-group -Zxz --build "$root" "dist/catcast_${version}_amd64.deb"
rm -r "$root"

cp android/build/outputs/apk/release/android-release.apk "dist/catcast-$version.apk"
ls -lh dist
