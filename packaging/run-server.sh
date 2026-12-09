#!/usr/bin/env sh
set -eu
DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
cd "$DIR"

if ! command -v java >/dev/null 2>&1; then
    echo "[ERROR] Java 25 not found. Install JDK 25 and add it to PATH." >&2
    exit 1
fi

exec java --enable-native-access=ALL-UNNAMED -jar "musicplayer-server.jar" "$@"
