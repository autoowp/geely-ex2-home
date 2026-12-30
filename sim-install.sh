#!/bin/bash
# Install the SIM build as a privileged system app on an EMULATOR (needs: emulator -writable-system). Never the car.
set -u
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")"
SERIAL=${ADB_SERIAL:-emulator-5554}
case "$SERIAL" in emulator-*) ;; *) echo "refusing non-emulator $SERIAL (could be the car)"; exit 1;; esac
ADB="${ADB:-adb}"
a() { timeout 120 "$ADB" -s "$SERIAL" "$@"; }
[ -f out/Ex2Launcher-sim.apk ] && [ -f out/privapp-permissions-ex2.xml ] || { echo "run: SIM=1 bash build.sh"; exit 1; }
a root; sleep 3; timeout 60 "$ADB" -s "$SERIAL" wait-for-device
a remount || { echo "remount failed: start the emulator with -writable-system (and: adb disable-verity, reboot)"; exit 1; }
a shell pm uninstall com.ex2.launcher >/dev/null 2>&1 || true # no-op if it is already a system app: files are overwritten
a shell mkdir -p /system/priv-app/Ex2Home || exit 1
a push out/Ex2Launcher-sim.apk /system/priv-app/Ex2Home/Ex2Home.apk || exit 1
a push out/privapp-permissions-ex2.xml /system/etc/permissions/privapp-permissions-ex2.xml || exit 1
a shell chmod 755 /system/priv-app/Ex2Home
a shell chmod 644 /system/priv-app/Ex2Home/Ex2Home.apk /system/etc/permissions/privapp-permissions-ex2.xml
# SplitHome reflects on hidden IActivityManager methods (only platform-signed apps are exempt on API 28); set before boot so the app starts with it
a shell settings put global hidden_api_policy_pre_p_apps 1
a shell settings put global hidden_api_policy_p_apps 1
# never force-stop the app mid-dock: its safety switch would turn the split off (reset with: pm clear com.ex2.launcher)
a reboot
sleep 8 # let it actually go down, or the next boot_completed is the old one
timeout 60 "$ADB" -s "$SERIAL" wait-for-device
for i in $(seq 1 90); do
  [ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 2
done
[ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] || { echo "boot timeout"; exit 1; }
a shell cmd package set-home-activity com.ex2.launcher/.HomeAlias
a shell am start -a android.intent.action.MAIN -c android.intent.category.HOME
