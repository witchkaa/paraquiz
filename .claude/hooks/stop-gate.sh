#!/usr/bin/env bash
# Stop: refuse to let the agent finish while lint, typecheck or tests are red (TS and Java).
set -uo pipefail
source "$(dirname "$0")/log.sh"
input=$(cat)
# Avoid infinite loops: if we already blocked once in this stop cycle, let it go.
if echo "$input" | grep -q '"stop_hook_active":true'; then log_hook Stop pass-second-attempt "-"; exit 0; fi
cd "${CLAUDE_PROJECT_DIR:-.}"
changed() { ! git diff --quiet HEAD -- "$@" 2>/dev/null || [ -n "$(git ls-files --others --exclude-standard "$@")" ]; }

if changed apps packages e2e; then
  if ! out=$(npm run -s typecheck 2>&1); then
    log_hook Stop BLOCK typecheck; echo "Typecheck is red. Fix it before finishing:" >&2; echo "$out" | tail -40 >&2; exit 2
  fi
  if ! out=$(npm test -s 2>&1); then
    log_hook Stop BLOCK ts-tests; echo "Unit tests are red. Fix them before finishing:" >&2; echo "$out" | tail -60 >&2; exit 2
  fi
fi
if changed server contract; then
  if ! out=$(./gradlew -q -p server check 2>&1); then
    log_hook Stop BLOCK java-check
    echo "Java check (-Werror, unit, ArchUnit, contract tests) is red. Fix it before finishing:" >&2
    echo "$out" | grep -vE "^WARNING|Sharing is only" | tail -60 >&2; exit 2
  fi
fi
log_hook Stop pass "-"
exit 0
