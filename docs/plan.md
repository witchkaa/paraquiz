# ParaQuiz — архітектурний план

> Похідний від [`spec.md`](spec.md). Рішення з альтернативами винесені в [ADR](adr/).

## 1. Загальна схема

```mermaid
flowchart LR
  subgraph Browser["Браузери"]
    H["Host UI<br/>(ноутбук + проєктор)"]
    P1["Player UI<br/>(телефон)"]
    P2["Player UI<br/>(телефон)"]
  end

  subgraph Server["Node.js сервер (один процес)"]
    HTTP["Express<br/>REST /api/quizzes<br/>+ статика web"]
    WS["Socket.IO gateway<br/>валідація zod"]
    RM["RoomManager<br/>PIN → GameRoom"]
    GR["GameRoom<br/>чиста state machine"]
    QS["QuizStore<br/>JSON-файли"]
  end

  H -- "REST" --> HTTP
  H <-- "WebSocket" --> WS
  P1 <-- "WebSocket" --> WS
  P2 <-- "WebSocket" --> WS
  HTTP --> QS
  WS --> RM --> GR
  RM --> QS

  SH["packages/shared<br/>протокол + схеми"]
  SH -. "типи" .-> Browser
  SH -. "типи + валідація" .-> WS
```

## 2. Структура монорепозиторію

```
packages/shared   # контракт: типи подій, zod-схеми, константи. Без залежностей від сервера/клієнта
apps/server       # Express + Socket.IO; domain/ (чиста логіка) окремо від transport/
apps/web          # React + Vite; host/ і player/ — дві окремі «аплікації» з одним роутером
e2e/              # Playwright: повна гра з ведучим і кількома гравцями
```

Чому монорепо з `shared`: протокол — єдине місце, де сервер і клієнт мусять збігатися.
Якщо його змінити, TypeScript підсвітить обидві сторони одразу. Це також дозволило
**паралельну розробку агентами**: спершу зафіксували контракт, потім два агенти незалежно
реалізували сервер і клієнт (див. [ai-log](ai-log/)).

## 3. Стан гри (state machine)

```mermaid
stateDiagram-v2
  [*] --> lobby: host:create
  lobby --> question: host:start (≥1 гравець)
  question --> reveal: час сплив / усі відповіли / host:next
  reveal --> leaderboard: host:next
  leaderboard --> question: host:next (є ще питання)
  leaderboard --> finished: host:next (останнє питання)
  reveal --> finished: host:next (останнє питання)
  finished --> [*]: GC через 30 хв
```

`GameRoom` не знає про сокети й таймери. Він приймає команди (`join`, `answer`, `next`, `tick`)
і повертає новий стан; час приходить через ін'єктований `Clock`. Тому всю логіку можна покрити
швидкими детермінованими юніт-тестами (NFR-6).

## 4. Протокол

Сервер — єдине джерело правди (NFR-2). Після кожної зміни сервер шле **повний знімок** стану,
персоналізований під роль: `host:state` ведучому, `player:state` кожному гравцю окремо.
Деталі — у [`packages/shared/src/protocol.ts`](../packages/shared/src/protocol.ts).

```mermaid
sequenceDiagram
  participant H as Host
  participant S as Server
  participant P as Player
  H->>S: host:create {quizId}
  S-->>H: ack {pin, hostToken}
  P->>S: player:join {pin, nickname}
  S-->>P: ack {playerId, sessionToken}
  S-->>H: host:state (lobby, players+1)
  H->>S: host:start
  S-->>H: host:state (question, correctIndex прихований до reveal)
  S-->>P: player:state (question БЕЗ правильної відповіді)
  P->>S: player:answer {questionIndex, choiceIndex}
  Note over S: час фіксує сервер
  S-->>H: host:state (answeredCount+1)
  Note over S: усі відповіли → reveal
  S-->>H: host:state (reveal: correctIndex, counts)
  S-->>P: player:state (lastResult: correct, +points)
```

## 5. Підрахунок балів (FR-13)

```
якщо правильно: points = round(1000 × (1 − elapsed / limit / 2)) + streakBonus
streakBonus     = min(streak − 1, 5) × 100   // друга правильна поспіль дає +100, максимум +500
інакше: 0, streak = 0
```

## 6. Задачі для агентів

| #   | Задача                                                 | Агент                     | Гілка            | Залежить від |
| --- | ------------------------------------------------------ | ------------------------- | ---------------- | ------------ |
| T1  | Контракт `packages/shared`                             | людина + architect        | `main`           | —            |
| T2  | `GameRoom` + scoring (TDD)                             | test-writer → implementer | `feature/server` | T1           |
| T3  | Socket.IO gateway, RoomManager, QuizStore, REST        | implementer               | `feature/server` | T2           |
| T4  | Host UI: список квізів, редактор, лобі, гра, подіум    | implementer               | `feature/web`    | T1           |
| T5  | Player UI: вхід, відповідь, результат, перепідключення | implementer               | `feature/web`    | T1           |
| T6  | e2e повної гри (Playwright)                            | test-writer               | `feature/e2e`    | T3, T5       |
| T7  | Незалежне рев'ю: безпека, real-time, UX                | reviewer ×3               | —                | T6           |
| T8  | Docker + CI                                            | implementer               | `main`           | T3, T5       |

T2–T3 і T4–T5 ішли **паралельно** в окремих git worktrees.
