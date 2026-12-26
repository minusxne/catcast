#!/bin/sh
# Installs catcast for the current user (no root). Run again to update.
# In the source it builds first; in the downloaded archive the app is already there.
#   ./install.sh             install
#   ./install.sh uninstall   remove it (settings in ~/.config/catcast stay)
set -eu
cd "$(dirname "$0")"

app="$HOME/.local/opt/catcast"
bin="$HOME/.local/bin/catcast"
entry="$HOME/.local/share/applications/catcast.desktop"
icon="$HOME/.local/share/icons/hicolor/scalable/apps/catcast.svg"

if [ "${1:-}" = uninstall ]; then
    rm -rf "$app" "$bin" "$entry" "$icon"
    echo "catcast removed."
    exit 0
fi

if [ -d app ]; then
    built=app
    share=.
else
    # The build needs a full JDK 17+ with jpackage; the result carries its own runtime.
    if [ -z "${JAVA_HOME:-}" ]; then
        for jdk in "$HOME"/.local/opt/jdk-* /usr/lib/jvm/*; do
            if [ -x "$jdk/bin/javac" ] && [ -x "$jdk/bin/jpackage" ]; then JAVA_HOME="$jdk"; break; fi
        done
    fi
    [ -x "${JAVA_HOME:-}/bin/javac" ] || { echo "Needs a full JDK 17 or newer. Set JAVA_HOME." >&2; exit 1; }
    export JAVA_HOME

    ./gradlew --console=plain -q :desktop:createDistributable
    built=desktop/build/compose/binaries/main/app/catcast
    share=assets
fi

mkdir -p "$(dirname "$app")" "$(dirname "$bin")" "$(dirname "$entry")" "$(dirname "$icon")"
rm -rf "$app"
cp -r "$built" "$app"
ln -sf "$app/bin/catcast" "$bin"
cp "$share/catcast.svg" "$icon"
# No MimeType: a user-level entry that claims file types becomes their default app straight away.
# Playlists are assigned from the Stremio page, when asked to.
sed "s|^Exec=catcast|Exec=\"$app/bin/catcast\"|" "$share/catcast.desktop" > "$entry"
command -v update-desktop-database >/dev/null && update-desktop-database "$(dirname "$entry")" 2>/dev/null || true
echo "Installed. Start it from the app menu or run: catcast"
