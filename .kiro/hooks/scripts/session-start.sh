#!/usr/bin/env bash
# SessionStart hook of sonolink-builder.
# Marks the start of the run in .kiro/logs (the Stop gate tests only the modules changed after this mark),
# resets the Stop gate counter and prints the progress summary into the agent context.

source "$(dirname "$0")/lib.sh"
read_payload

sid="$(json_field session_id)"
log_activity SessionStart "session=${sid:-unknown}"
wc -l < "$ACTIVITY_LOG" | tr -d ' ' > "$LOG_DIR/run-start"
echo 0 > "$LOG_DIR/stop-gate.count"

bash "$(dirname "$0")/progress.sh" < /dev/null
exit 0
