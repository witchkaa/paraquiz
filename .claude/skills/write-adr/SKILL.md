---
name: write-adr
description: Writes an Architecture Decision Record in docs/adr using the project template. Use when a design choice with real alternatives is made.
---
# Writing an ADR

1. Find the next number: `ls docs/adr | sort | tail -1`.
2. Copy `docs/adr/0000-template.md` to `docs/adr/NNNN-<kebab-title>.md`.
3. Fill: context with linked FR/NFR, at least 2 alternatives in the table with honest minuses for the chosen one,
   the decision, and consequences including "when to revisit".
4. Ukrainian language, concise. Link the ADR from `docs/plan.md` if it changes the architecture.
5. Commit: `docs(adr): NNNN <title>`.
