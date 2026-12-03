#!/usr/bin/env bash
# Workspace PostFileSave hook on *.kt files: names the unit tests related to the saved file.
# It only prints a reminder (well under a second); running Gradle on every save would stall the agent.
# The Stop gate of sonolink-builder runs the tests for real at the end of a turn.

source "$(dirname "$0")/lib.sh"
read_payload

p="$(payload_paths | grep -m1 -E '\.kts?$')"
[ -z "$p" ] && p="$(printf '%s' "$PAYLOAD" | grep -oE '"[^"]*\.kts?"' | head -n 1 | tr -d '"' | json_unescape_norm)"
[ -z "$p" ] && exit 0
r="$(rel_path "$p")"
module="${r%%/*}"
task="$(module_test_task "$module")"
[ -z "$task" ] && exit 0

filter=""
case "$r" in
    */src/main/kotlin/*.kt)
        base="$(basename "$r" .kt)"
        test_file="${r/src\/main\/kotlin/src/test/kotlin}"
        test_file="${test_file%.kt}Test.kt"
        [ -f "$test_file" ] && filter=" --tests '*.${base}Test'" ;;
    */src/test/kotlin/*.kt)
        filter=" --tests '*.$(basename "$r" .kt)'" ;;
esac

echo "Saved $r. Related tests: ./gradlew $task$filter (PowerShell: .\\gradlew.bat $task$filter)"
exit 0
