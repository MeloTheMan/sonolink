#!/usr/bin/env bash
# SessionStart hook of sonolink-device-tester: what is connected, which APKs exist, what is still open.
# Every adb call is bounded so the hook stays well under its 25 s timeout.

source "$(dirname "$0")/lib.sh"
read_payload

SERIAL="${SONOLINK_ADB_SERIAL:-R58NB4DTY4L}"

echo "## Device context (SessionStart hook)"
if command -v adb >/dev/null 2>&1; then
    state="$(timeout 8 adb -s "$SERIAL" get-state 2>/dev/null | tr -d '\r')"
    if [ "$state" = "device" ]; then
        model="$(timeout 4 adb -s "$SERIAL" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
        release="$(timeout 4 adb -s "$SERIAL" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')"
        battery="$(timeout 4 adb -s "$SERIAL" shell dumpsys battery 2>/dev/null | grep -m1 'level' | tr -d '\r ')"
        echo "- Phone $SERIAL connected: $model, Android $release, battery $battery"
        pkgs="$(timeout 4 adb -s "$SERIAL" shell pm list packages dev.sonolink 2>/dev/null | tr -d '\r' | sed 's/^package://' | tr '\n' ' ')"
        echo "- Installed SonoLink packages: ${pkgs:-none}"
    else
        echo "- Phone $SERIAL is NOT available (state: ${state:-no answer}). Output of adb devices:"
        timeout 8 adb devices 2>/dev/null | tr -d '\r' | sed 's/^/  /'
    fi
else
    echo "- adb is not on PATH (expected at E:/Android/Sdk/platform-tools/adb.exe)."
fi

for apk in check-games/build/outputs/apk/release/check-games-release.apk \
    check-games/build/outputs/apk/debug/check-games-debug.apk \
    sonoclip/build/outputs/apk/release/sonoclip-release.apk \
    sonoclip/build/outputs/apk/debug/sonoclip-debug.apk; do
    if [ -f "$apk" ]; then
        echo "- APK $apk: $(( $(stat -c %s "$apk") / 1024 )) KiB, built $(date -r "$apk" '+%Y-%m-%d %H:%M')"
    fi
done

if [ -f .kiro/specs/DEVICE_FEEDBACK.md ]; then
    open="$(grep -E '^[[:space:]]*- \[ \]' .kiro/specs/DEVICE_FEEDBACK.md)"
    if [ -n "$open" ]; then
        echo "- Open items in .kiro/specs/DEVICE_FEEDBACK.md (re-check them):"
        printf '%s\n' "$open" | head -n 15 | sed -E 's/^[[:space:]]*/  /'
    fi
fi
exit 0
