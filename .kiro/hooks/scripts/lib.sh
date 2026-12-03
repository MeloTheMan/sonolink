#!/usr/bin/env bash
# Shared helpers for the SonoLink Kiro hooks. Sourced by the other scripts, never run directly.
# Pure Git Bash tooling (bash, sed, awk, grep): no jq, python or node needed.

set -u

HOOK_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
cd "$HOOK_ROOT" || exit 0
# Windows form of the root (D:/SonoLink-Kiroween) when running under Git Bash.
HOOK_ROOT_W="$(pwd -W 2>/dev/null || pwd)"

LOG_DIR="$HOOK_ROOT/.kiro/logs"
ACTIVITY_LOG="$LOG_DIR/activity.log"
mkdir -p "$LOG_DIR"

PAYLOAD=""

# Reads the hook event JSON from stdin (empty when stdin is a terminal).
read_payload() {
    if [ ! -t 0 ]; then
        PAYLOAD="$(cat)"
    fi
}

# json_field NAME: first string value of key NAME in $PAYLOAD, still JSON-escaped.
json_field() {
    printf '%s' "$PAYLOAD" \
        | grep -oE "\"$1\"[[:space:]]*:[[:space:]]*\"([^\"\\\\]|\\\\.)*\"" \
        | head -n 1 \
        | sed -E "s/^\"$1\"[[:space:]]*:[[:space:]]*\"//; s/\"\$//"
}

# Unescapes a JSON string value and turns every backslash into '/', so Windows paths compare like POSIX ones.
json_unescape_norm() {
    sed -e 's/\\\\/\x01/g' -e 's/\\n/\n/g' -e 's/\\r//g' -e 's/\\t/ /g' -e 's/\\"/"/g' \
        -e 's/\\u003e/>/g' -e 's/\\u003c/</g' -e 's/\\u0026/\&/g' -e 's/\\u0027/'"'"'/g' \
        -e 's/\x01/\//g' -e 's/\\/\//g' -e 's#//*#/#g'
}

# File paths named in the tool input of $PAYLOAD (keys path/file_path/..., or a "paths" array), one per line.
payload_paths() {
    local input="${PAYLOAD%%\"tool_response\"*}"
    {
        printf '%s' "$input" \
            | grep -oE '"(path|file_path|filePath|target_file|source|destination)"[[:space:]]*:[[:space:]]*"([^"\\]|\\.)*"' \
            | sed -E 's/^"[A-Za-z_]+"[[:space:]]*:[[:space:]]*"//; s/"$//'
        printf '%s' "$input" \
            | grep -oE '"paths"[[:space:]]*:[[:space:]]*\[[^]]*\]' \
            | sed -E 's/^"paths"[[:space:]]*:[[:space:]]*//' \
            | grep -oE '"([^"\\]|\\.)*"' \
            | sed -E 's/^"//; s/"$//'
    } | json_unescape_norm
}

# rel_path PATH: PATH relative to the repo root when it lies inside it, with '/' separators.
rel_path() {
    local p="${1//\\//}"
    local lp="${p,,}" lw="${HOOK_ROOT_W,,}/" lu="${HOOK_ROOT,,}/"
    if [[ "$lp" == "$lw"* ]]; then
        p="${p:${#lw}}"
    elif [[ "$lp" == "$lu"* ]]; then
        p="${p:${#lu}}"
    fi
    p="${p#./}"
    printf '%s' "$p"
}

# log_activity KIND TEXT: one audit line in .kiro/logs/activity.log.
log_activity() {
    printf '%s %s %s\n' "$(date '+%Y-%m-%dT%H:%M:%S%z')" "$1" "$2" >> "$ACTIVITY_LOG"
}

# json_escape TEXT: TEXT as the inside of a JSON string literal.
json_escape() {
    printf '%s' "$1" \
        | tr -d '\000-\010\013\014\016-\037' \
        | sed -e 's/\r$//' -e 's/\\/\\\\/g' -e 's/"/\\"/g' -e 's/\t/\\t/g' \
        | awk 'BEGIN { ORS = "" } NR > 1 { print "\\n" } { print }'
}

# module_test_task MODULE: the Gradle unit-test task of a SonoLink module (empty for unknown modules).
module_test_task() {
    case "$1" in
        sonolink-core | check-engine) printf ':%s:test' "$1" ;;
        sonolink-android | check-games | sonoclip) printf ':%s:testDebugUnitTest' "$1" ;;
        *) printf '' ;;
    esac
}
