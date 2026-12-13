#!/usr/bin/env bash
# Claude <-> Codex bridge for native Orbit. Claude builds; Codex (OpenAI) reviews, debugs and suggests ideas.
# Every exchange is appended to collab/THREAD.md so both sides (and the user) see the whole conversation.
# Codex runs READ-ONLY: it can read the code and run read-only commands, never edit files.
#
#   tools/codex.sh ask    "message"            new thread with Codex (keeps the thread id)
#   tools/codex.sh reply  "message"            continue the same thread (Codex remembers it)
#   tools/codex.sh review <file...>            ask for a bug review of these files (continues the thread)
#   tools/codex.sh ideas  "<page or area>"     ask for improvement ideas -> also appended to IDEAS.md
#   tools/codex.sh model  <name>               switch model (e.g. gpt-6.3-astra); saved in collab/model
#
# Output: Codex's last message on stdout, also saved to collab/last.md.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
C="$ROOT/collab"; mkdir -p "$C"
THREAD="$C/THREAD.md"; LAST="$C/last.md"; SID="$C/session-id"
MODEL="$(cat "$C/model" 2>/dev/null || echo "")"
cmd="${1:-}"; shift || true

ROLE="You are Codex, working with Claude (Anthropic) on 'Orbit', the user's Minecraft launcher, being ported from a web UI (Downloads/orbit/ui + src, JS) to a native Rust/egui app (Downloads/orbit/native). Claude writes the code. Your job: review, debug, and suggest ideas, precisely and concretely (file:line, what is wrong, why, the fix). You are read-only: never edit files. Rules of the project are in native/PORTING.md (look must match the web Orbit 1:1 or better; no red in the UI; never touch the user's account, PC settings or running game). Be direct; no filler."

run_codex() {  # $1 = prompt text, $2 = resume|new
  local prompt="$1" mode="$2" args=(exec --skip-git-repo-check -s read-only -C "$ROOT/.." -o "$LAST")
  [ -n "$MODEL" ] && args+=(-m "$MODEL")
  if [ "$mode" = resume ] && [ -s "$SID" ]; then
    codex "${args[@]}" resume "$(cat "$SID")" "$prompt" </dev/null >/dev/null 2>"$C/stderr.log" || { echo "codex failed: $(tail -5 "$C/stderr.log")" >&2; exit 1; }
  else
    codex "${args[@]}" --json "$ROLE

$prompt" </dev/null > "$C/events.jsonl" 2>"$C/stderr.log" || { echo "codex failed: $(tail -5 "$C/stderr.log")" >&2; exit 1; }
    # remember the thread id for replies
    grep -o '"thread_id":"[^"]*"' "$C/events.jsonl" | head -1 | cut -d'"' -f4 > "$SID" || true
    [ -s "$SID" ] || grep -o '"session_id":"[^"]*"' "$C/events.jsonl" | head -1 | cut -d'"' -f4 > "$SID" || true
  fi
}

log() { printf '\n## %s · %s\n\n%s\n' "$1" "$(date '+%Y-%m-%d %H:%M')" "$2" >> "$THREAD"; }

case "$cmd" in
  ask)    msg="$*"; log "Claude" "$msg"; run_codex "$msg" new ;;
  reply)  msg="$*"; log "Claude" "$msg"; run_codex "$msg" resume ;;
  review) msg="Review these files for real bugs (correctness, crashes, data loss, safety rules, mismatches with the web Orbit they port). Rank most severe first, file:line, concrete fix. Skip style nits. Files: $*"
          log "Claude" "$msg"; run_codex "$msg" "$( [ -s "$SID" ] && echo resume || echo new )" ;;
  ideas)  msg="Give your best concrete ideas to make this part of native Orbit better than the web version (speed, look, features, UX): $*. Numbered list, each one line + why."
          log "Claude" "$msg"; run_codex "$msg" "$( [ -s "$SID" ] && echo resume || echo new )"
          { printf '\n## Codex ideas: %s (%s)\n\n' "$*" "$(date '+%Y-%m-%d')"; cat "$LAST"; } >> "$ROOT/IDEAS.md" ;;
  model)  echo "$1" > "$C/model"; echo "model set to $1"; exit 0 ;;
  *)      sed -n '2,13p' "$0"; exit 1 ;;
esac
log "Codex" "$(cat "$LAST")"
cat "$LAST"
