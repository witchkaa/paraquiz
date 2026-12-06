#!/usr/bin/env bash
# PostToolUse(Edit|Write): format + lint the file the agent just changed.
# Lint errors are fed back to the agent (exit 2 -> stderr is shown to Claude).
set -uo pipefail
file=$(node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{console.log(JSON.parse(s).tool_input?.file_path??"")}catch{console.log("")}})')
case "$file" in
  *.ts|*.tsx|*.js|*.json|*.css) ;;
  *) exit 0 ;;
esac
[ -f "$file" ] || exit 0
cd "${CLAUDE_PROJECT_DIR:-.}"
if ! out=$(npx --no-install biome check --write "$file" 2>&1); then
  echo "Biome found problems in $file — fix them:" >&2
  echo "$out" | tail -30 >&2
  exit 2
fi
exit 0
