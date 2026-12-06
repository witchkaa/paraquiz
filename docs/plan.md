# ParaQuiz — архітектурний план v2

> Похідний від [`spec.md`](spec.md) v2. Рішення з альтернативами — в [ADR](adr/).
> v1 (Node.js, один процес) лишився в історії git: гілки `feature/server`, `feature/web`. Чому перейшли — [ADR-0009](adr/0009-java-backend.md).

## 1. Розгортання

```mermaid
flowchart LR
  subgraph Clients["Браузери"]
    H["Host UI<br/>ноутбук + проєктор"]
    P["Player UI × 1000<br/>телефони"]
  end

  N["nginx<br/>балансувальник<br/>WebSocket upgrade"]

  subgraph Cluster["Stateless інстанси (Spring Boot 4, Java 25)"]
    S1["server-1"]
    S2["server-2"]
  end

  R[("Redis<br/>стан кімнат · локи<br/>pub/sub · дедлайни<br/>rate limit")]
  F[("Квізи<br/>JSON-файли")]

  H -- "HTTPS + WS" --> N
  P -- "WS" --> N
  N --> S1 & S2
  S1 <--> R
  S2 <--> R
  S1 & S2 --> F
```

Будь-який інстанс обслуговує будь-яку кімнату ([ADR-0011](adr/0011-redis-stateless-instances.md)).
Гравці однієї кімнати можуть сидіти на різних інстансах — зміни розходяться через Redis pub/sub.

## 2. Гексагональна архітектура сервера

```mermaid
flowchart TB
  subgraph in["Вхідні адаптери"]
    WS["adapter.in.ws<br/>WebSocket, конверти,<br/>JSON Schema, rate limit, ping/pong"]
    REST["adapter.in.rest<br/>/api/quizzes, /api/health"]
  end

  subgraph app["application"]
    GS["GameService<br/>use cases"]
    PIN(["port.in"])
    POUT(["port.out:<br/>RoomStore · RoomLock · RoomEventBus<br/>DeadlineScheduler · JoinRateLimiter<br/>QuizRepository · TokenRegistry"])
  end

  subgraph dom["domain (чиста Java, без Spring)"]
    GR["GameRoom<br/>state machine"]
    SC["Scoring"]
    LC["LatencyCompensation"]
    IA["ItemAnalysis"]
    VW["ViewProjector<br/>HostView / PlayerView"]
  end

  subgraph out["Вихідні адаптери"]
    RD["adapter.out.redis"]
    MEM["adapter.out.memory"]
    FILE["adapter.out.file"]
  end

  WS --> PIN --> GS
  REST --> PIN
  GS --> GR & VW
  GR --> SC & LC & IA
  GS --> POUT
  RD -.implements.-> POUT
  MEM -.implements.-> POUT
  FILE -.implements.-> POUT
```

Правила залежностей перевіряє `ArchitectureTest` (ArchUnit) — порушення ламає збірку ([ADR-0015](adr/0015-hexagonal-architecture.md)).

## 3. Шлях однієї відповіді через кластер

```mermaid
sequenceDiagram
  autonumber
  participant P as Гравець (на server-2)
  participant S2 as server-2
  participant R as Redis
  participant S1 as server-1
  participant H as Ведучий (на server-1)

  P->>S2: player:answer {q, choice}
  Note over S2: JSON Schema ✓ · rate limit ✓<br/>compensation = fanout + minRTT (≤500 мс)
  S2->>R: SET lock:room:PIN NX PX 2000
  S2->>R: GET room:PIN
  Note over S2: GameRoom.answer(...) — чистий домен
  S2->>R: SET room:PIN (version+1)
  S2->>R: PUBLISH room-events {PIN, version}
  S2->>R: EVAL unlock (лише свій токен)
  S2-->>P: ack {ok:true}
  R-->>S1: room-events {PIN}
  R-->>S2: room-events {PIN}
  S1-->>H: host:state (answeredCount+1)
  S2-->>P: player:state (myAnswer)
```

## 4. Стан гри

```mermaid
stateDiagram-v2
  [*] --> lobby: host:create
  lobby --> question: host:start (≥1 гравець)
  question --> reveal: дедлайн (DeadlineScheduler) / усі підключені відповіли / host:next
  reveal --> leaderboard: host:next
  reveal --> finished: host:next (останнє питання)
  leaderboard --> question: host:next
  finished --> [*]: TTL у Redis 30 хв
  note right of finished: ItemAnalysis → HostView.analytics
```

## 5. Чесний таймінг ([ADR-0012](adr/0012-latency-compensation-rate-limit.md))

```
reaction     = receivedAt − sentAt − RTT
compensation = min( (sentAt − startedAt) + minRTT(останні 10 пінгів), 500 мс )
elapsed      = clamp(receivedAt − startedAt − compensation, 0, timeLimit)
points       = round(1000 × (1 − elapsed/limit/2)) + min(streak − 1, 5) × 100
```

## 6. Задачі для агентів (хвиля 2)

| # | Задача | Агенти | Гілка | Залежить |
|---|---|---|---|---|
| T9 | Контракт v2, ADR 0009–0016, каркас Gradle | людина + головний агент | `feature/v2` | — |
| T10 | Порт 130 TS-тестів домену в JUnit + нові тести (компенсація, аналітика) | test-writer | `feature/java-core` | T9 |
| T11 | Домен + application + in-memory адаптери, ArchUnit | implementer | `feature/java-core` | T10 |
| T12 | Web: WebSocket-клієнт з конвертами, reconnect, pong, екран аналітики, CSV | implementer | `feature/web-v2` | T9 |
| T13 | WebSocket + REST + file адаптери, контрактні тести | implementer | `feature/java-ws` | T11 |
| T14 | Redis-адаптери, Testcontainers, тест failover | implementer | `feature/java-redis` | T11 |
| T15 | docker compose (nginx + 2 інстанси + Redis), e2e, k6 | implementer + test-writer | `feature/v2` | T13, T14 |
| T16 | Панель рев'ю: безпека, розподілені системи, архітектура | reviewer × 3 | — | T15 |

T10–T11 ∥ T12, потім T13 ∥ T14 — паралельно в окремих git worktrees.
