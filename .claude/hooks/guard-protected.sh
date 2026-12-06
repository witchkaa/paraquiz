#!/usr/bin/env bash
# PreToolUse(Edit|Write): block edits to secrets, lockfile and git internals.
set -uo pipefail
file=$(node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{console.log(JSON.parse(s).tool_input?.file_path??"")}catch{console.log("")}})')
case "$file" in
  *.env|*.env.*|*/.env|*/.env.*)
    [[ "$file" == *.env.example ]] && exit 0
    echo "Blocked: agents must not edit env files ($file). Ask the human." >&2; exit 2 ;;
  *package-lock.json)
    echo "Blocked: do not edit package-lock.json by hand. Use npm install." >&2; exit 2 ;;
  */.git/*)
    echo "Blocked: do not touch .git internals." >&2; exit 2 ;;
esac
exit 0
