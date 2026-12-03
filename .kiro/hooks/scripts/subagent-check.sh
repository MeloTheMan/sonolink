#!/usr/bin/env bash
# SubagentStop hook of sonolink-builder (matcher: the two SonoLink subagents).
# Logs the subagent run and checks that it left its report on disk:
#   sonolink-reviewer      -> a file in .kiro/reviews/ written in the last 60 minutes
#   sonolink-device-tester -> .kiro/specs/DEVICE_FEEDBACK.md written in the last 60 minutes
# If the report is missing it asks the subagent, once per run, to write it before returning.

source "$(dirname "$0")/lib.sh"
read_payload

name="$(json_field agent_name)"
id="$(json_field agent_id)"
log_activity SubagentStop "${name:-unknown}"

case "$name" in
    sonolink-reviewer)
        report="$(find .kiro/reviews -name '*.md' -mmin -60 2>/dev/null | head -n 1)"
        want="the review file .kiro/reviews/<phase>.md" ;;
    sonolink-device-tester)
        report="$(find .kiro/specs -maxdepth 1 -name DEVICE_FEEDBACK.md -mmin -60 2>/dev/null | head -n 1)"
        want="your results in .kiro/specs/DEVICE_FEEDBACK.md" ;;
    *) exit 0 ;;
esac

[ -n "$report" ] && exit 0

asked="$LOG_DIR/subagent-asked.txt"
key="${id:-$name}"
grep -qxF "$key" "$asked" 2>/dev/null && exit 0
echo "$key" >> "$asked"

reason="Before returning, write $want, in the format given in your instructions. Then give your short summary."
printf '{"decision":"block","reason":"%s"}\n' "$(json_escape "$reason")"
exit 0
