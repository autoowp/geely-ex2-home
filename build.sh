#!/bin/bash
# Ex2 Home build (Git Bash). Output: out/Ex2Launcher.apk (platform-signed, for the car)
# SIM=1 bash build.sh -> out/Ex2Launcher-sim.apk (no sharedUserId, debug-signed, meta-data ex2.sim=true, for an emulator)
set -euo pipefail
unset MSYS_NO_PATHCONV # callers set it for adb; it breaks the key store path
trap 'echo "BUILD FAILED at line $LINENO"' ERR
cd "$(dirname "$0")"
[ ! -f build.local.sh ] || . ./build.local.sh # this PC's paths, not in git
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17}" "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
JDK="$JAVA_HOME"
SDK="$ANDROID_HOME"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-35/android.jar"
[ "${SIM:-0}" = 1 ] || KEYS="${EX2_KEYS:?set EX2_KEYS to the folder with platform.pk8 and platform.x509.pem}"
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH"
SRC=src/com/ex2/launcher
SIM="${SIM:-0}"

# keep the other variant's APK; wipe intermediates only
mkdir -p out
rm -rf out/bridge out/pc out/classes out/dex out/gen out/res.zip out/unsigned.apk out/aligned.apk out/AndroidManifest-sim.xml
mkdir -p out/pc out/classes out/dex out/gen

MANIFEST=AndroidManifest.xml
if [ "$SIM" = "1" ]; then
  echo "== SIM manifest (no sharedUserId, ex2.sim meta-data)"
  MANIFEST=out/AndroidManifest-sim.xml
  sed -e '/android:sharedUserId=/d' \
      -e 's#<uses-library android:name="android.car" android:required="false"/>#&\n        <meta-data android:name="ex2.sim" android:value="true"/>#' \
      AndroidManifest.xml > "$MANIFEST"
  # SIM only: see other apps' tasks so SplitHome finds the Maps task (the car has this via the system uid)
  sed -i 's#^\( *\)<application#\1<uses-permission android:name="android.permission.REAL_GET_TASKS"/>\n\1<uses-permission android:name="android.permission.READ_NETWORK_USAGE_HISTORY"/>\n&#' "$MANIFEST"
  # privileged-permission whitelist for /system/priv-app (the API 28 privileged ones this manifest requests)
  { echo '<?xml version="1.0" encoding="utf-8"?>'; echo '<permissions>'; echo '    <privapp-permissions package="com.ex2.launcher">'
    for p in MANAGE_ACTIVITY_STACKS MEDIA_CONTENT_CONTROL REORDER_TASKS REAL_GET_TASKS READ_NETWORK_USAGE_HISTORY; do
      grep -q "android.permission.$p\"" "$MANIFEST" && echo "        <permission name=\"android.permission.$p\"/>"
    done
    echo '    </privapp-permissions>'; echo '</permissions>'; } > out/privapp-permissions-ex2.xml
  grep -q 'ex2.sim' "$MANIFEST" && ! grep -q sharedUserId "$MANIFEST" || { echo "SIM manifest edit failed"; exit 1; }
fi

echo "== Logic self-check (PC JVM)"
javac -encoding UTF-8 -d out/pc $SRC/Logic.java
java -ea -Dfile.encoding=UTF-8 -cp out/pc com.ex2.launcher.Logic

echo "== bridge dex (compiled against stubs; stubs are not packaged) + JVM routing test"
# "a;C:/b" classpaths get mangled by Git Bash without MSYS2_ARG_CONV_EXCL
mkdir -p out/bridge/stubs out/bridge/classes out/bridge/test out/bridge/assets/assets
MSYS2_ARG_CONV_EXCL="*" javac -encoding UTF-8 --release 8 -Xlint:-options -cp "$AJAR" -d out/bridge/stubs $(find bridge/stubs -name '*.java')
MSYS2_ARG_CONV_EXCL="*" javac -encoding UTF-8 --release 8 -Xlint:-options -cp "out/bridge/stubs;$AJAR" -d out/bridge/classes bridge/src/com/ex2/bridge/*.java
MSYS2_ARG_CONV_EXCL="*" javac -encoding UTF-8 -cp "out/bridge/stubs;out/bridge/classes;$AJAR" -d out/bridge/test bridge/test/BridgeTest.java
MSYS2_ARG_CONV_EXCL="*" java -ea -cp "out/bridge/stubs;out/bridge/classes;out/bridge/test;$AJAR" BridgeTest
"$BT/d8.bat" --min-api 28 --lib "$AJAR" --classpath out/bridge/stubs --output out/bridge/assets/assets $(find out/bridge/classes -name '*.class')
mv out/bridge/assets/assets/classes.dex out/bridge/assets/assets/bridge.dex

echo "== aapt2 compile + link (resources, R.java)"
"$BT/aapt2.exe" compile --dir res -o out/res.zip
"$BT/aapt2.exe" link -o out/unsigned.apk --manifest "$MANIFEST" -I "$AJAR" \
  --min-sdk-version 28 --target-sdk-version 28 --java out/gen out/res.zip

echo "== javac"
javac -encoding UTF-8 --release 8 -Xlint:-options -cp "$AJAR" -d out/classes $SRC/*.java $(find out/gen -name R.java)

echo "== d8"
"$BT/d8.bat" --min-api 28 --lib "$AJAR" --output out/dex $(find out/classes -name '*.class')
jar uMf out/unsigned.apk -C out/dex classes.dex
jar uMf out/unsigned.apk -C out/bridge/assets assets/bridge.dex

echo "== zipalign + sign"
"$BT/zipalign.exe" -f -p 4 out/unsigned.apk out/aligned.apk
if [ "$SIM" = "1" ]; then
  KS="$HOME/.android/debug.keystore"
  if [ ! -f "$KS" ]; then # never committed: out/ is git-ignored
    KS=out/debug.keystore
    [ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
      -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
  fi
  "$BT/apksigner.bat" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
    --out out/Ex2Launcher-sim.apk out/aligned.apk
  rm -f out/Ex2Launcher-sim.apk.idsig
  echo "== built out/Ex2Launcher-sim.apk"
else
  "$BT/apksigner.bat" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" \
    --out out/Ex2Launcher.apk out/aligned.apk
  rm -f out/Ex2Launcher.apk.idsig
  echo "== built out/Ex2Launcher.apk"
fi
