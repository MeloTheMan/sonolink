#!/usr/bin/env bash
# PostToolUse (matcher "write"): one line per changed file in .kiro/logs/activity.log:
#   <ISO time> <tool> <path relative to the repo>
# This is the audit trail of what the agents wrote, and the input of the Stop gate (changed modules).

source "$(dirname "$0")/lib.sh"
read_payload

tool="$(json_field tool_name)"
[ -z "$tool" ] && tool="write"

while IFS= read -r p; do
    [ -z "$p" ] && continue
    r="$(rel_path "$p")"
    case "$r" in .kiro/logs/*) continue ;; esac
    log_activity "$tool" "$r"
done < <(payload_paths)

exit 0
