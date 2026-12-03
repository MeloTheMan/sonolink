#!/usr/bin/env bash
# PreToolUse guard for the SonoLink agents.
#   bash .kiro/hooks/scripts/guard.sh shell   (matcher "shell": execute_bash / execute_pwsh)
#   bash .kiro/hooks/scripts/guard.sh write   (matcher "write": file write tools)
# Exit 2 with the reason on stderr blocks the call (Kiro returns the reason to the model). Exit 0 allows it.
# Blocks: git push, commit --amend / --no-verify (-n) / hook overrides, reset --hard, clean, rebase, checkout or
# restore of files, recursive deletes outside build dirs, any edit of .kiro/agents or .kiro/settings, and
# destructive adb commands (reboot, uninstalling other apps, ...). Plain git add and git commit are allowed.

source "$(dirname "$0")/lib.sh"
read_payload
mode="${1:-shell}"

block() {
    log_activity BLOCKED "$mode: $1"
    printf 'Blocked by .kiro/hooks/scripts/guard.sh: %s\n' "$1" >&2
    exit 2
}

# ---------------------------------------------------------------- write tools
if [ "$mode" = "write" ]; then
    while IFS= read -r p; do
        [ -z "$p" ] && continue
        r="$(rel_path "$p")"
        case "/${r,,}" in
            */.kiro/agents/* | */.kiro/settings/* | */.git/*)
                block "writing $r is not allowed: .kiro/agents, .kiro/settings and .git are owned by the user." ;;
        esac
    done < <(payload_paths)
    exit 0
fi

# ---------------------------------------------------------------- shell tools
raw="$(json_field command)"
[ -z "$raw" ] && raw="$PAYLOAD"
cmd="$(printf '%s' "$raw" | json_unescape_norm)"
[ -z "$cmd" ] && exit 0

# Split into simple commands on ; && || | and newlines. Redirections such as 2>&1 stay inside a segment.
segs="${cmd//&&/$'\n'}"
segs="${segs//||/$'\n'}"
segs="${segs//;/$'\n'}"
segs="${segs//|/$'\n'}"

re_git='(^|[^[:alnum:]_./-])git(\.exe)?([[:space:]]+-c[[:space:]]+[^[:space:]]+|[[:space:]]+--[a-z-]+(=[^[:space:]]+)?)*[[:space:]]+'
re_git_push="${re_git}push([[:space:]]|$)"
re_git_commit="${re_git}commit([[:space:]]|$)"
re_git_rebase="${re_git}rebase([[:space:]]|$)"
re_git_hooks_off='(^|[[:space:]])-c[[:space:]]+core\.hookspath='
re_git_checkout_files="${re_git}checkout([[:space:]].*)?[[:space:]](--|\.|-f|--force|--ours|--theirs|-p|--patch)([[:space:]]|$)"
re_git_restore="${re_git}restore([[:space:]]|$)"
re_git_restore_staged_only='[[:space:]](--staged|-s)([[:space:]]|$)'
re_git_restore_worktree='[[:space:]](--worktree|-w|-sw|-ws)([[:space:]]|$)'
re_git_reset="${re_git}reset([[:space:]].*)?[[:space:]]--hard"
re_git_clean="${re_git}clean([[:space:]]|$)"
re_protected='\.kiro/(agents|settings)([/"'"'"'[:space:]]|$)'
re_redirect_protected='>[[:space:]]*["'"'"']?[^[:space:]]*\.kiro/(agents|settings)'
re_writer_protected='(^|[^[:alnum:]_-])(sed([[:space:]]+-[a-z]+)*[[:space:]]+-i|perl[[:space:]]+-[a-z]*i|tee|cp|mv|rm|rmdir|del|touch|chmod|ln|install|set-content|add-content|out-file|remove-item|move-item|copy-item|new-item|rename-item|clear-content)([[:space:]]|$).*\.kiro/(agents|settings)'
re_dotnet_write='(writealltext|writeallbytes|writealllines|appendalltext|file\]::delete|file\]::move|file\]::copy)'
re_agent_cli='kiro-cli(\.exe)?([[:space:]]+[^[:space:]]+)*[[:space:]]+agent[[:space:]]+(edit|create|upgrade|migrate|set-default)'
re_adb='(^|[^[:alnum:]_.-])adb(\.exe)?([[:space:]]|$)'
re_adb_danger='[[:space:]](reboot|root|unroot|remount|disable-verity|enable-verity|sideload|wipe)([[:space:]]|$)'
re_adb_pkg='[[:space:]](uninstall|pm[[:space:]]+(uninstall|clear|disable|disable-user|hide))([[:space:]]+-[a-z]+)*[[:space:]]+([^[:space:]]+)'
re_adb_shell_danger='[[:space:]]shell([[:space:]].*)?[[:space:]](settings[[:space:]]+put|svc[[:space:]]+(wifi|data|bluetooth)|reboot)'
re_adb_rm='[[:space:]]shell([[:space:]].*)?[[:space:]]rm[[:space:]]+-[a-z]*r'
re_adb_rm_ok='(/data/local/tmp/sonolink|/sdcard/sonolink)'
re_delete_cmd='(^|[[:space:](){}])(rm|remove-item|ri|del|erase|rd|rmdir)([[:space:]]|$)'
re_safe_dir='/(build|\.gradle|\.kotlin|\.cxx)/'
re_safe_kiro='/\.kiro/(logs|device-runs)/'
re_tmp='^(/tmp(/|$)|\$\{?(tmp|temp|tmpdir)\}?(/|$)|\$env:(tmp|temp)(/|$)|[a-z]:/users/[^/]+/appdata/local/temp(/|$)|/[a-z]/users/[^/]+/appdata/local/temp(/|$))'

# Quote-aware word splitting of one segment (no expansion, nothing is executed).
tokenize() {
    awk '{
        n = length($0); tok = ""; q = ""; has = 0
        for (i = 1; i <= n; i++) {
            c = substr($0, i, 1)
            if (q != "") { if (c == q) q = ""; else tok = tok c; continue }
            if (c == "\"" || c == "\047") { q = c; has = 1; continue }
            if (c == " " || c == "\t") { if (tok != "" || has) print tok; tok = ""; has = 0; continue }
            tok = tok c
        }
        if (tok != "" || has) print tok
    }'
}

# Checks the options of one git commit segment: blocks --amend and --no-verify, including unambiguous prefixes
# (--am, --no-ver) and the short form -n inside clusters such as -an. Values of -m/-F/-c/-C/-t are skipped.
check_commit() {
    local seg="$1" tok lt skip_next=0 seen=0 i c
    local -a toks
    mapfile -t toks < <(printf '%s\n' "$seg" | tokenize)
    for tok in "${toks[@]}"; do
        if [ $seen = 0 ]; then [ "${tok,,}" = commit ] && seen=1; continue; fi
        if [ $skip_next = 1 ]; then skip_next=0; continue; fi
        lt="${tok,,}"
        case "$lt" in
            --) break ;;
            --message | --file | --reuse-message | --reedit-message | --template | --author | --date | --fixup | --squash | --trailer | --cleanup)
                skip_next=1; continue ;;
            --*=*) lt="${lt%%=*}" ;;
        esac
        if [[ "$lt" == --* ]]; then
            if [[ ${#lt} -ge 4 && "--amend" == "$lt"* ]]; then block "git commit --amend is not allowed: make a new commit."; fi
            if [[ ${#lt} -ge 6 && "--no-verify" == "$lt"* ]]; then block "git commit --no-verify is not allowed."; fi
            continue
        fi
        if [[ "$tok" =~ ^-[A-Za-z]+$ ]]; then
            for ((i = 1; i < ${#tok}; i++)); do
                c="${tok:$i:1}"
                [ "$c" = n ] && block "git commit -n (--no-verify) is not allowed."
                case "$c" in
                    m | F | c | C | t) [ $((i + 1)) -eq ${#tok} ] && skip_next=1; break ;;
                esac
            done
        fi
    done
}

# Returns 0 when deleting target $1 recursively is harmless (build outputs, temp dirs, hook logs).
safe_target() {
    local t="${1,,}"
    t="${t%/}"
    t="${t#./}"
    [ -z "$t" ] && return 1
    [[ "/$t/" == */../* ]] && return 1
    [[ "$t" =~ $re_tmp ]] && return 0
    [[ "$t" == *'$'* || "$t" == *'`'* || "$t" == *'('* ]] && return 1
    [[ "/$t/" =~ $re_safe_dir ]] && return 0
    [[ "/$t/" =~ $re_safe_kiro ]] && return 0
    return 1
}

# Checks one simple command that may be a recursive delete.
check_delete() {
    local seg="$1" name="" recursive=0 skip_next=0 tok lt
    local -a toks targets=()
    mapfile -t toks < <(printf '%s\n' "$seg" | tokenize)
    local i=0
    # Skip wrappers and shell keywords in front of the command word.
    while [ $i -lt ${#toks[@]} ]; do
        lt="${toks[$i],,}"
        case "$lt" in
            sudo | command | builtin | exec | nohup | time | then | do | else | xargs | '(' | '{' | '&' | '.' | 'cmd' | 'cmd.exe' | '/c')
                i=$((i + 1)) ;;
            *) break ;;
        esac
    done
    [ $i -ge ${#toks[@]} ] && return 0
    name="${toks[$i],,}"
    name="${name##*/}"
    name="${name%.exe}"
    name="${name#[(\{]}"
    case "$name" in
        rm | remove-item | ri | del | erase | rd | rmdir) ;;
        *) return 0 ;;
    esac
    for ((i = i + 1; i < ${#toks[@]}; i++)); do
        tok="${toks[$i]}"
        lt="${tok,,}"
        if [ $skip_next = 1 ]; then skip_next=0; continue; fi
        case "$lt" in
            *'>'* | *'<'*) [[ "$lt" == '>' || "$lt" == '>>' || "$lt" == '2>' ]] && skip_next=1; continue ;;
            --recursive | -recurse | -rec | -recu | -recur | -r | /s) recursive=1; continue ;;
            -erroraction | -ea | -warningaction | -wa | -include | -exclude | -filter | -confirm:*) skip_next=1; continue ;;
            --) continue ;;
            -*)
                # Short bash flags such as -rf, -fr, -Rv; PowerShell -Force/-fo is not recursive.
                if [[ "$lt" =~ ^-[a-z]{1,4}$ && "$lt" == *r* && "$lt" != -fo* ]]; then recursive=1; fi
                continue ;;
            /q) continue ;;
        esac
        IFS=',' read -r -a parts <<< "$tok"
        targets+=("${parts[@]}")
    done
    [ $recursive = 0 ] && return 0
    [ ${#targets[@]} -eq 0 ] && block "recursive delete with targets that cannot be checked: '$seg'. Name the build directories explicitly."
    for tok in "${targets[@]}"; do
        safe_target "$tok" || block "recursive delete of '$tok' is outside build directories (allowed: */build, .gradle, .kotlin, .cxx, temp dirs, .kiro/logs). Delete specific files instead."
    done
}

while IFS= read -r seg; do
    seg="${seg#"${seg%%[![:space:]]*}"}"
    [ -z "$seg" ] && continue
    ls="${seg,,}"

    [[ "$ls" =~ $re_git_push ]] && block "git push is not allowed (ROADMAP rules of the road: commit each phase locally, never push)."
    if [[ "$ls" =~ $re_git_commit ]]; then
        [[ "$ls" =~ $re_git_hooks_off ]] && block "overriding core.hooksPath is not allowed (same as --no-verify)."
        check_commit "$seg"
    fi
    [[ "$ls" =~ $re_git_rebase ]] && block "git rebase is not allowed: it rewrites history."
    [[ "$ls" =~ $re_git_reset ]] && block "git reset --hard is not allowed: it discards work."
    [[ "$ls" =~ $re_git_clean ]] && block "git clean is not allowed: it deletes untracked work."
    [[ "$ls" =~ $re_git_checkout_files ]] && block "git checkout of files is not allowed: it discards uncommitted changes."
    if [[ "$ls" =~ $re_git_restore ]]; then
        if [[ ! "$ls" =~ $re_git_restore_staged_only || "$ls" =~ $re_git_restore_worktree ]]; then
            block "git restore of the working tree is not allowed: it discards uncommitted changes (git restore --staged is fine)."
        fi
    fi

    if [[ "$ls" =~ $re_protected ]]; then
        if [[ "$ls" =~ $re_redirect_protected || "$ls" =~ $re_writer_protected || "$ls" =~ $re_dotnet_write ]]; then
            block "modifying .kiro/agents or .kiro/settings is not allowed: they are owned by the user."
        fi
    fi
    [[ "$ls" =~ $re_agent_cli ]] && block "kiro-cli agent edit/create/upgrade/migrate rewrites agent configs, which are owned by the user."

    if [[ "$ls" =~ $re_adb ]]; then
        [[ "$ls" =~ $re_adb_danger ]] && block "adb ${BASH_REMATCH[1]} is not allowed on the test phone."
        if [[ "$ls" =~ $re_adb_pkg ]]; then
            pkg="${BASH_REMATCH[4]:-}"
            [[ "$pkg" == dev.sonolink.* ]] || block "adb may only uninstall or clear dev.sonolink.* packages, not '$pkg'."
        fi
        [[ "$ls" =~ $re_adb_shell_danger ]] && block "changing device settings or rebooting through adb shell is not allowed."
        if [[ "$ls" =~ $re_adb_rm && ! "$ls" =~ $re_adb_rm_ok ]]; then
            block "adb shell rm -r is only allowed under /data/local/tmp/sonolink* or /sdcard/sonolink*."
        fi
        continue
    fi

    [[ "$ls" =~ $re_delete_cmd ]] && check_delete "$seg"
done <<< "$segs"

exit 0
