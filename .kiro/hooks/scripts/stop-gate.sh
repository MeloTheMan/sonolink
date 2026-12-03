#!/usr/bin/env bash
# Stop gate of sonolink-builder (trigger Stop, hook timeout 900 s).
# Runs the unit tests of the modules changed since the run started (from .kiro/logs/activity.log after the
# SessionStart mark), or "./gradlew test" when unsure. If they fail it prints
#   {"decision":"block","reason":"<failing tests>"}
# so the builder takes another turn to fix them. After 3 consecutive blocks it stops blocking until the
# tests pass or the next SessionStart, and it never exits 1
# (exit 1 would also start another turn).
# STOP_GATE_DRY_RUN=1 prints the Gradle tasks it would run, without running them.

source "$(dirname "$0")/lib.sh"
read_payload

MAX_BLOCKS=3
COUNT_FILE="$LOG_DIR/stop-gate.count"
MARK="$LOG_DIR/run-start"
OUT="$LOG_DIR/stop-gate-last.log"
STAMP="$LOG_DIR/stop-gate.stamp"
GRADLE_TIMEOUT=870

count="$(cat "$COUNT_FILE" 2>/dev/null)"
[[ "$count" =~ ^[0-9]+$ ]] || count=0

[ -f ./gradlew ] || exit 0

# Already blocked MAX_BLOCKS times in a row in this run: let the agent stop, without another long test run.
# The counter goes back to 0 when the tests pass or at the next SessionStart.
if [ "$count" -ge "$MAX_BLOCKS" ]; then
    log_activity StopGate "gave-up-after-$MAX_BLOCKS-blocks"
    echo "Stop gate: tests still failed after $MAX_BLOCKS consecutive blocks; not blocking again. Log: $OUT" >&2
    exit 0
fi

declare -A changed=()
full=0
if [ -f "$MARK" ] && [ -f "$ACTIVITY_LOG" ]; then
    start="$(head -n 1 "$MARK")"
    [[ "$start" =~ ^[0-9]+$ ]] || start=0
    while read -r _ts tool path; do
        case "$tool" in BLOCKED | SessionStart | SubagentStop | StopGate) continue ;; esac
        case "$path" in
            sonolink-core/* | check-engine/* | sonolink-android/* | check-games/* | sonoclip/*)
                changed[${path%%/*}]=1 ;;
            settings.gradle.kts | build.gradle.kts | gradle.properties | gradle/*)
                full=1 ;;
        esac
    done < <(tail -n +"$((start + 1))" "$ACTIVITY_LOG")
    # Files written through the shell do not reach the activity log: also look at modification times.
    for m in sonolink-core check-engine sonolink-android check-games sonoclip; do
        [ -d "$m" ] || continue
        if [ -n "$(find "$m/src" "$m/build.gradle.kts" -type f -newer "$MARK" 2>/dev/null | head -n 1)" ]; then
            changed[$m]=1
        fi
    done
    [ -n "$(find settings.gradle.kts build.gradle.kts gradle.properties gradle/libs.versions.toml \
        -newer "$MARK" 2>/dev/null | head -n 1)" ] && full=1
else
    full=1
fi

tasks=()
if [ $full = 1 ]; then
    tasks=(test)
else
    # check-engine tests exercise sonolink-core through the simulated medium, so a core change runs both.
    [ -n "${changed[sonolink-core]:-}" ] && changed[check-engine]=1
    for m in sonolink-core check-engine sonolink-android check-games sonoclip; do
        [ -n "${changed[$m]:-}" ] || continue
        grep -qF "\":$m\"" settings.gradle.kts 2>/dev/null || continue
        tasks+=("$(module_test_task "$m")")
    done
fi

if [ ${#tasks[@]} -eq 0 ]; then
    echo 0 > "$COUNT_FILE"
    exit 0
fi

if [ "${STOP_GATE_DRY_RUN:-0}" = 1 ]; then
    echo "stop-gate dry run: ./gradlew --offline --continue -q ${tasks[*]} (blocks so far: $count)" >&2
    exit 0
fi

run_gradle() {
    timeout "$GRADLE_TIMEOUT" ./gradlew "$@" --continue -q --console=plain "${tasks[@]}" < /dev/null > "$OUT" 2>&1
}

touch "$STAMP"
run_gradle --offline
rc=$?
if [ $rc -ne 0 ] && [ $rc -ne 124 ] && grep -qiE 'offline mode|no cached version|could not resolve' "$OUT"; then
    run_gradle
    rc=$?
fi

if [ $rc -eq 124 ]; then
    log_activity StopGate "timeout ${tasks[*]}"
    echo "Stop gate: tests did not finish within ${GRADLE_TIMEOUT} s; not blocking." >&2
    exit 0
fi

if [ $rc -eq 0 ]; then
    echo 0 > "$COUNT_FILE"
    log_activity StopGate "pass ${tasks[*]}"
    exit 0
fi


count=$((count + 1))
echo "$count" > "$COUNT_FILE"
log_activity StopGate "block-$count ${tasks[*]}"

failing="$(find . -path '*/build/test-results/*' -name 'TEST-*.xml' -newer "$STAMP" 2>/dev/null \
    | xargs -r awk '
        /<testcase / {
            cls = ""; nm = ""
            if (match($0, /classname="[^"]*"/)) cls = substr($0, RSTART + 11, RLENGTH - 12)
            if (match($0, / name="[^"]*"/)) nm = substr($0, RSTART + 7, RLENGTH - 8)
        }
        /<failure|<error / {
            msg = ""
            if (match($0, /message="[^"]*"/)) msg = substr($0, RSTART + 9, RLENGTH - 10)
            gsub(/&quot;/, "\"", msg); gsub(/&lt;/, "<", msg); gsub(/&gt;/, ">", msg); gsub(/&amp;/, "\\&", msg)
            gsub(/&#10;/, " ", msg)
            if (length(msg) > 200) msg = substr(msg, 1, 200) "..."
            print "- " cls " > " nm ": " msg
        }' \
    | head -n 30)"
details="$(grep -E '^e: |^w: .*error|FAILED|^\* What went wrong|^> |^Execution failed' "$OUT" | head -n 30)"
[ -z "$details" ] && details="$(tail -n 25 "$OUT")"

reason="Stop gate (block $count of $MAX_BLOCKS): ./gradlew ${tasks[*]} failed.
Failing tests:
${failing:-(none parsed from the JUnit XML reports: probably a compilation or configuration error)}
Build output:
$details
Full log: .kiro/logs/stop-gate-last.log. Fix the failures, re-run these tests, then finish your answer."

printf '{"decision":"block","reason":"%s"}\n' "$(json_escape "$reason")"
exit 0
