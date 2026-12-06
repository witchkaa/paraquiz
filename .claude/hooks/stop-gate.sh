#!/usr/bin/env bash
# Stop: refuse to let the agent finish while typecheck or unit tests are red.
set -uo pipefail
input=$(cat)
# Avoid infinite loops: if we already blocked once in this stop cycle, let it go.
if echo "$input" | grep -q '"stop_hook_active":true'; then exit 0; fi
cd "${CLAUDE_PROJECT_DIR:-.}"
# Nothing changed -> nothing to verify.
if git diff --quiet HEAD -- apps packages e2e 2>/dev/null && [ -z "$(git ls-files --others --exclude-standard apps packages e2e)" ]; then
  exit 0
fi
if ! out=$(npm run -s typecheck 2>&1); then
  echo "Typecheck is red. Fix it before finishing:" >&2; echo "$out" | tail -40 >&2; exit 2
fi
if ! out=$(npm test -s 2>&1); then
  echo "Unit tests are red. Fix them before finishing:" >&2; echo "$out" | tail -60 >&2; exit 2
fi
exit 0
