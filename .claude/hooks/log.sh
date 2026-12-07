#!/usr/bin/env bash
# Appends one line per hook decision to .claude/hooks/activity.log (gitignored), so we can show that hooks fired.
log_hook() { # $1 hook name, $2 decision, $3 detail
  printf '%s\t%s\t%s\t%s\n' "$(date -u +%FT%TZ)" "$1" "$2" "$3" >> "${CLAUDE_PROJECT_DIR:-.}/.claude/hooks/activity.log"
}
