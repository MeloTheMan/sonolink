#!/usr/bin/env bash
# Progress summary built from the specs:
#   ticked/total tasks per spec, next unticked task in ROADMAP order, open items of DEVICE_FEEDBACK.md,
#   latest review verdicts.
#   bash progress.sh             Markdown summary (SessionStart hooks; stdout goes into the agent context)
#   bash progress.sh --compact   same, framed for PostCompact (re-injected after the conversation is compacted)
#   bash progress.sh --oneline   one line appended to .kiro/logs/progress.log (file-save hook on tasks.md)

source "$(dirname "$0")/lib.sh"
read_payload
mode="${1:-}"

SPECS=".kiro/specs"
ROADMAP="$SPECS/ROADMAP.md"
FEEDBACK="$SPECS/DEVICE_FEEDBACK.md"

spec_of() {
    case "$1" in
        S*) printf 'sonolink-sdk' ;;
        C*) printf 'check-games' ;;
        K*) printf 'sonoclip' ;;
    esac
}

counts=""
for spec in sonolink-sdk check-games sonoclip; do
    f="$SPECS/$spec/tasks.md"
    [ -f "$f" ] || continue
    total=$(grep -cE '^- \[[ xX]\] [SCK][0-9]+\.' "$f")
    ticked=$(grep -cE '^- \[[xX]\] [SCK][0-9]+\.' "$f")
    counts="$counts$spec $ticked/$total, "
done
counts="${counts%, }"

# First unticked task in ROADMAP order, and the rest of its phase.
next=""
next_phase=""
phase_left=""
if [ -f "$ROADMAP" ]; then
    while IFS='|' read -r _ phase ids _; do
        phase="$(printf '%s' "$phase" | sed -E 's/^[[:space:]]+|[[:space:]]+$//g')"
        for id in $(printf '%s' "$ids" | grep -oE '[SCK][0-9]+'); do
            f="$SPECS/$(spec_of "$id")/tasks.md"
            [ -f "$f" ] || continue
            line="$(grep -m1 -E "^- \[ \] $id\." "$f" | sed -E 's/^- \[ \] //')"
            [ -z "$line" ] && continue
            if [ -z "$next" ]; then
                next="$line"
                next_phase="$phase"
            elif [ "$phase" = "$next_phase" ]; then
                phase_left="$phase_left $id"
            fi
        done
        [ -n "$next" ] && [ "$phase" != "$next_phase" ] && break
    done < <(grep -E '^\| [0-9]+\. ' "$ROADMAP")
fi

open_count=0
open_items=""
if [ -f "$FEEDBACK" ]; then
    open_items="$(grep -E '^[[:space:]]*- \[ \]' "$FEEDBACK")"
    [ -n "$open_items" ] && open_count=$(printf '%s\n' "$open_items" | wc -l | tr -d ' ')
fi

if [ "$mode" = "--oneline" ]; then
    printf '%s %s | next: %s | device feedback open: %s\n' \
        "$(date '+%Y-%m-%dT%H:%M:%S%z')" "$counts" "${next%% (*}" "$open_count" >> "$LOG_DIR/progress.log"
    exit 0
fi

if [ "$mode" = "--compact" ]; then
    echo "## SonoLink progress (re-injected after compaction by the PostCompact hook)"
else
    echo "## SonoLink progress (SessionStart hook, $(date -u '+%Y-%m-%d %H:%M UTC'))"
fi
echo "- Tasks ticked: ${counts:-no tasks.md found}"
if [ -n "$next" ]; then
    echo "- Next unticked task (ROADMAP order): $next [phase: $next_phase]"
    [ -n "$phase_left" ] && echo "- Also left in this phase:$phase_left"
else
    echo "- Every ROADMAP task is ticked."
fi
if [ -f "$FEEDBACK" ]; then
    echo "- Device feedback: $open_count open item(s) in $FEEDBACK"
    [ -n "$open_items" ] && printf '%s\n' "$open_items" | head -n 12 | sed -E 's/^[[:space:]]*/  /'
fi
if ls .kiro/reviews/*.md >/dev/null 2>&1; then
    for r in $(ls -t .kiro/reviews/*.md | head -n 3); do
        verdict="$(grep -m1 -iE '^\**verdict' "$r" | sed -E 's/\*//g')"
        echo "- Review $r: ${verdict:-no verdict line}"
    done
fi
if [ "$mode" = "--compact" ]; then
    echo "- Reminder: work task by task in ROADMAP order; after each task build, test, fix, then tick it in tasks.md. No git commit or push."
fi
exit 0
