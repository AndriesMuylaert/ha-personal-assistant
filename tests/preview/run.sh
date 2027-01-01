#!/bin/sh
# Draws the pictures in docs and the icon of the integration. Needs: apt install fonts-roboto-unhinted libandroid-json-java
set -eu
cd "$(dirname "$0")"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
JSON=/usr/share/java/com.android.json.jar
javac -nowarn -cp "$JSON" -d "$OUT" $(find . ../../android-app/app/src/main/java/be/sm08p/assistant/core \
    ../../android-app/app/src/main/java/be/sm08p/assistant/Painter.java -name '*.java')
mkdir -p ../../docs
java -Djava.awt.headless=true -cp "$OUT:$JSON" be.sm08p.assistant.Preview ../../docs \
    ../../custom_components/voice_satellite_android/brand
