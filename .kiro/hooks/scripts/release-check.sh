#!/usr/bin/env bash
# Manual hook "release-check": builds both release APKs, lists their sizes and checks that no merged
# release manifest asks for INTERNET (product principle 1).
#   bash release-check.sh               starts the check in the background and returns at once
#                                       (hooks must stay under 30 s); report in .kiro/logs/release-check.log
#   bash release-check.sh --foreground  runs it in the terminal and prints the report

source "$(dirname "$0")/lib.sh"
REPORT="$LOG_DIR/release-check.log"

if [ "${1:-}" != "--foreground" ]; then
    nohup bash "$0" --foreground < /dev/null > "$REPORT" 2>&1 &
    echo "release-check started in the background (pid $!). Report: .kiro/logs/release-check.log"
    exit 0
fi

echo "release-check $(date '+%Y-%m-%d %H:%M:%S')"
if [ ! -f ./gradlew ]; then
    echo "FAIL: ./gradlew not found"
    exit 1
fi
./gradlew assembleRelease --console=plain -q < /dev/null
rc=$?
echo "assembleRelease exit code: $rc"

status=$rc
for apk in check-games/build/outputs/apk/release/check-games-release.apk \
    sonoclip/build/outputs/apk/release/sonoclip-release.apk; do
    if [ -f "$apk" ]; then
        printf '%-60s %8d KiB  %s\n' "$apk" $(( $(stat -c %s "$apk") / 1024 )) "$(date -r "$apk" '+%Y-%m-%d %H:%M')"
    else
        echo "MISSING $apk"
        status=1
    fi
done

manifests="$(find check-games/build/intermediates sonoclip/build/intermediates -name AndroidManifest.xml \
    -path '*merged_manifest*' -path '*elease*' 2>/dev/null)"
if [ -z "$manifests" ]; then
    echo "No merged release manifest found."
else
    hits="$(printf '%s\n' "$manifests" | xargs grep -l 'android.permission.INTERNET' 2>/dev/null)"
    if [ -n "$hits" ]; then
        echo "FAIL: INTERNET permission found in:"
        printf '  %s\n' $hits
        status=1
    else
        echo "OK: no INTERNET permission in $(printf '%s\n' "$manifests" | wc -l | tr -d ' ') merged release manifest(s)."
    fi
fi
echo "release-check result: $([ $status -eq 0 ] && echo PASS || echo FAIL)"
exit $status
