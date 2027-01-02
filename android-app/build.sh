#!/bin/sh
# Builds the APK without Android Studio, on Ubuntu or Debian. Needs:
#   apt install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 openjdk-21-jdk-headless
set -eu
cd "$(dirname "$0")"
SDK=/usr/lib/android-sdk/platforms/android-23/android.jar
SRC=app/src/main
VERSION=$(sed -n 's/.*versionName "\(.*\)".*/\1/p' app/build.gradle)
CODE=$(sed -n 's/.*versionCode \([0-9]*\).*/\1/p' app/build.gradle)
if [ ! -f signing.p12 ]; then
    echo "signing.p12 is missing. See 'Building the app' in README.md." >&2
    exit 1
fi
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir "$OUT/gen" "$OUT/classes" "$OUT/stubs"

# Gradle takes the package name from build.gradle, aapt needs it in the manifest.
sed 's|<manifest |<manifest package="be.sm08p.assistant" |' "$SRC/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
aapt package -f -M "$OUT/AndroidManifest.xml" -S "$SRC/res" -A "$SRC/assets" -I "$SDK" -J "$OUT/gen" \
    -F "$OUT/app.apk" --min-sdk-version 26 --target-sdk-version 29 \
    --version-code "$CODE" --version-name "$VERSION"
find "$SRC/java" "$OUT/gen" -name '*.java' > "$OUT/sources"
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$SDK" -d "$OUT/stubs" $(find stubs -name '*.java')
javac -nowarn -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath "$SDK" -cp "$OUT/stubs" -d "$OUT/classes" @"$OUT/sources"
dalvik-exchange --dex --min-sdk-version=26 --output="$OUT/classes.dex" "$OUT/classes"
(cd "$OUT" && aapt add app.apk classes.dex > /dev/null)
zipalign -f 4 "$OUT/app.apk" "$OUT/aligned.apk"
apksigner sign --ks signing.p12 --ks-type PKCS12 --ks-key-alias assistant --ks-pass pass:sm08p-assistant \
    --out ../Personal-Assistant-for-Android-Tablet.apk "$OUT/aligned.apk"
rm -f ../Personal-Assistant-for-Android-Tablet.apk.idsig
echo "Built Personal-Assistant-for-Android-Tablet.apk $VERSION"
