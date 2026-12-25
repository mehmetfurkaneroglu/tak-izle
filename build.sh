#!/bin/bash
# Builds build/tak-izle.apk with the Android SDK's own tools: no Gradle, no downloads. Libraries are in libs/.
# Needs SDK platform 35, build-tools 36.0.0 and JDK 17+. Signs with the debug key unless KEYSTORE and KEYSTORE_PASS are set.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
export KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
BT="$SDK/build-tools/36.0.0"
JAR="$SDK/platforms/android-35/android.jar"
[ -f "$JAR" ] || { echo "Android SDK platform 35 not found; set ANDROID_HOME" >&2; exit 1; }
rm -rf build && mkdir -p build/{lib,rules,gen,classes,dex}

for a in libs/*.aar; do
    n=$(basename "$a" .aar)
    unzip -qo "$a" classes.jar -d "build/lib/$n"
    mv "build/lib/$n/classes.jar" "build/lib/$n.jar"; rmdir "build/lib/$n"
    unzip -p "$a" proguard.txt > "build/rules/$n.pro" 2>/dev/null || true
done
cp libs/*.jar build/lib/

"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -I "$JAR" --manifest app/src/main/AndroidManifest.xml --custom-package tr.tabletfilm \
    --rename-manifest-package tr.tabletfilm --min-sdk-version 27 --target-sdk-version 30 \
    --version-code 5 --version-name 1.4 --java build/gen --proguard build/rules/aapt.pro \
    -o build/base.apk build/res.zip

CP=$(printf '%s:' build/lib/*.jar)
javac -nowarn -Xlint:-options --release 17 -encoding UTF-8 -cp "$CP$JAR" -d build/classes \
    $(find app/src/main/java build/gen -name '*.java')
jar cf build/app.jar -C build/classes .

RULES=(--pg-conf rules.pro)
for r in build/rules/*.pro; do RULES+=(--pg-conf "$r"); done
java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 27 --lib "$JAR" \
    "${RULES[@]}" --output build/dex build/app.jar build/lib/*.jar

cp build/base.apk build/unaligned.apk
(cd build/dex && zip -q ../unaligned.apk classes*.dex)
"$BT/zipalign" -f 4 build/unaligned.apk build/tak-izle.apk
"$BT/apksigner" sign --ks "${KEYSTORE:-$HOME/.android/debug.keystore}" \
    --ks-pass "env:KEYSTORE_PASS" build/tak-izle.apk
ls -la build/tak-izle.apk
