# ADR-0015: Гексагональна архітектура сервера з перевіркою ArchUnit

- **Статус:** прийнято
- **Дата:** 2026-12-06
- **Вимоги:** NFR-6, NFR-8

## Рішення
```
dev.paraquiz
├── domain        чиста модель: GameRoom, Scoring, LatencyCompensation, ItemAnalysis. Без Spring, без I/O
├── application   use cases (GameService) + порти: in (команди), out (RoomStore, RoomLock, EventBus, ...)
├── adapter
│   ├── in.ws     WebSocket: конверти, JSON Schema валідація, rate limit, ping/pong
│   ├── in.rest   REST /api/quizzes, /api/health
│   ├── out.redis RoomStore, RoomLock, EventBus, DeadlineScheduler, JoinRateLimiter на Redis
│   ├── out.memory ті самі порти в пам'яті (профіль memory, тести)
│   └── out.file  QuizRepository на JSON-файлах
└── config        Spring-конфігурація, профілі memory / redis
```
Правила (перевіряє `ArchitectureTest` на ArchUnit, ламає збірку):
1. `domain` не залежить ні від чого, крім JDK.
2. `application` залежить лише від `domain`.
3. Адаптери не залежать один від одного.
4. Spring-анотації лише в `adapter` і `config`.

## Розглянуті варіанти
Шарова архітектура (controller/service/repository) — простіше, але домен зростається зі Spring
і Redis, і його не можна тестувати без контексту. У нас домен — серце системи (state machine,
бали, аналітика), тому ізоляція виправдана.

## Наслідки
Перехід memory ↔ redis — це лише профіль Spring. Домен тестується за мілісекунди.

## Відомі компроміси (рев'ю 2026-12-07, D1)
- **Вхідний WS-адаптер сам відновлює агрегат.** `RoomQueries.findRoom` і подія `RoomChanged` віддають
  транспорту весь `GameRoomSnapshot`. `RoomProjection` викликає `GameRoom.restore(...)` і будує views в
  адаптері, поза локом. Технічно адаптер міг би викликати й команди відновленої кімнати в обхід
  `GameService`. NFR-1 тримається на тому, що адаптер викликає лише `hostView()` / `playerView()`.
  `ArchitectureTest` цього не перевіряє.
- **Views у домені мають форму JSON.** `HostView` / `PlayerView` містять дискримінатор `role`,
  `QuestionAnalytics` використовує `null` замість NaN, а `domain/view` повторює `contract/schemas/views`
  поле в поле. Тому зміна контракту зачіпає домен.
- **Чому свідомо лишили.** Виправлення означає окремий порт читання, що повертає готові views, DTO-шар в
  адаптері і нове правило ArchUnit «`adapter.in..` не залежить від `domain.game..`». Це великий
  рефакторинг без зміни поведінки. Під час виправлення знахідок рев'ю ризик від нього більший за користь.
  Від витоку ключа захищає тест NFR-1 на views.
- **Переглянути,** коли з'явиться другий вхідний транспорт (наприклад, SSE чи REST-читання стану), коли
  контракт views змінюватиметься частіше за домен або перед першим зовнішнім контриб'ютором, який може не
  знати цієї домовленості.
