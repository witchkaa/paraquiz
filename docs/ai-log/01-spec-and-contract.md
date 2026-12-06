# 01 · Спека → план → ADR → контракт

**Порядок:** `spec.md` → `plan.md` + ADR 0001–0008 → каркас монорепо → **контракт** `packages/shared` → `.claude/`.
Жодного рядка ігрової логіки, доки контракт не закомічено. Причина: два агенти мали писати сервер і клієнт
паралельно, не бачачи одне одного, і зустрітись могли лише на контракті.

## Перевірка хуків вручну
```text
$ echo '{"tool_input":{"file_path":"/x/.env"}}' | .claude/hooks/guard-protected.sh
Blocked: agents must not edit env files (/x/.env). Ask the human.      → exit 2 (агенту показується причина)

$ (файл з `const a: any = 1`) | .claude/hooks/format-file.sh
× Unexpected any. Specify a different type.   lint/suspicious/noExplicitAny   → exit 2
```

## Що пішло не так
- Biome 2 почав форматувати Markdown (таблиці в спеці) і frontmatter у файлах агентів. Markdown виключили з Biome:
  ризик зламати YAML-frontmatter субагентів вищий, ніж користь від вирівняних таблиць.
- Конфіг Biome одразу вимагав `biome migrate` (`recommended` → `preset`). Виправлено до коміту.
