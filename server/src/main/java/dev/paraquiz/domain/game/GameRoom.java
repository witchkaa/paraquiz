package dev.paraquiz.domain.game;

import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import dev.paraquiz.domain.analytics.ItemAnalysis;
import dev.paraquiz.domain.game.GameRoomSnapshot.AnswerSnapshot;
import dev.paraquiz.domain.game.GameRoomSnapshot.PlayerSnapshot;
import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import dev.paraquiz.domain.view.AnswerResult;
import dev.paraquiz.domain.view.GameAnalytics;
import dev.paraquiz.domain.view.HostQuestion;
import dev.paraquiz.domain.view.HostView;
import dev.paraquiz.domain.view.LeaderboardEntry;
import dev.paraquiz.domain.view.PlayerQuestion;
import dev.paraquiz.domain.view.PlayerSummary;
import dev.paraquiz.domain.view.PlayerView;
import dev.paraquiz.domain.view.RevealInfo;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * One game: the authoritative state machine {@code LOBBY -> QUESTION -> REVEAL -> LEADERBOARD -> ... -> FINISHED}
 * (plan §4, ADR-0004).
 *
 * <p>Why it looks like this:
 *
 * <ul>
 *   <li>No sockets, timers or wall clock: time comes from the injected {@link InstantSource} (ADR-0005) and the
 *       transport calls {@link #tick()} when {@link #roundDeadline()} passes. That makes every rule unit-testable.
 *   <li>Refusals are {@link Result} values, never exceptions; a rejected command changes nothing, not even
 *       {@link #version()}.
 *   <li>The state is mutable but private; {@link #snapshot()} / {@link #restore} convert it to and from an immutable
 *       value so stateless instances can keep rooms in Redis (ADR-0011).
 *   <li>{@link #hostView()} and {@link #playerView(String)} are the only way state leaves the room, built field by field
 *       so the key cannot leak to players during a round (NFR-1).
 * </ul>
 *
 * <p>Not thread-safe: callers serialize access per room (the application layer holds a per-PIN lock).
 */
public final class GameRoom {

    private static final int MAX_NICKNAME_LENGTH = 20;

    /** Letters (by category) that render as nothing; see {@link #normaliseNickname}. */
    private static final Set<Integer> INVISIBLE_FILLERS = Set.of(0x115F, 0x1160, 0x17B4, 0x17B5, 0x2800, 0x3164, 0xFFA0);

    /** Nickname order for leaderboard ties: Unicode code point order, independent of locale and UTF-16 surrogates. */
    private static final Comparator<String> CODE_POINT_ORDER = (a, b) -> {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i);
            int cb = b.codePointAt(j);
            if (ca != cb) {
                return Integer.compare(ca, cb);
            }
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    };

    private final String pin;
    private final Quiz quiz;
    private final int maxPlayers;
    private final InstantSource clock;
    private final Supplier<String> idGenerator;
    private final Map<String, Player> players = new LinkedHashMap<>();
    private Phase phase;
    private int questionIndex;
    private Optional<Instant> questionStartedAt;
    private long version;
    private List<LeaderboardEntry> leaderboardCache;
    private Map<String, Integer> leaderboardRanks = Map.of();
    private long leaderboardCacheVersion = -1;

    private GameRoom(GameRoomSnapshot state, InstantSource clock, Supplier<String> idGenerator) {
        this.pin = state.pin();
        this.quiz = state.quiz();
        this.maxPlayers = state.maxPlayers();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.phase = state.phase();
        this.questionIndex = state.questionIndex();
        this.questionStartedAt = state.questionStartedAt();
        this.version = state.version();
        state.players().forEach(p -> players.put(p.id(), Player.from(p)));
    }

    /** A fresh room in the lobby. */
    public static GameRoom create(
            String pin, Quiz quiz, InstantSource clock, Supplier<String> idGenerator, int maxPlayers) {
        if (maxPlayers < 1) {
            throw new IllegalArgumentException("maxPlayers must be >= 1");
        }
        GameRoomSnapshot initial =
                new GameRoomSnapshot(pin, quiz, maxPlayers, Phase.LOBBY, -1, Optional.empty(), 0, List.of());
        return new GameRoom(initial, clock, idGenerator);
    }

    /** Rebuilds a room from {@link #snapshot()}; the result behaves exactly like the room that produced it. */
    public static GameRoom restore(GameRoomSnapshot snapshot, InstantSource clock, Supplier<String> idGenerator) {
        return new GameRoom(snapshot, clock, idGenerator);
    }

    /** A deep immutable copy of the whole state. */
    public GameRoomSnapshot snapshot() {
        return new GameRoomSnapshot(
                pin,
                quiz,
                maxPlayers,
                phase,
                questionIndex,
                questionStartedAt,
                version,
                players.values().stream().map(Player::toSnapshot).toList());
    }

    public String pin() {
        return pin;
    }

    public Phase phase() {
        return phase;
    }

    /** The current question, {@code -1} in the lobby. */
    public int questionIndex() {
        return questionIndex;
    }

    /** Incremented on every successful state change; the application layer uses it to detect "something changed". */
    public long version() {
        return version;
    }

    /** The displayed end of the running round ({@code startedAt + timeLimit}); empty outside QUESTION. */
    public Optional<Instant> roundEndsAt() {
        return phase == Phase.QUESTION
                ? questionStartedAt.map(start -> start.plus(currentQuestion().timeLimit()))
                : Optional.empty();
    }

    /**
     * When {@link #tick()} closes the round: {@code roundEndsAt + LATE_GRACE + LatencyCompensation.MAX}. Later than the
     * displayed end so that a player with maximum compensation who answered within the grace window is still accepted.
     */
    public Optional<Instant> roundDeadline() {
        return roundEndsAt().map(end -> end.plus(LatencyCompensation.LATE_GRACE).plus(LatencyCompensation.MAX));
    }

    // ---- commands ---------------------------------------------------------------------------------------------------

    /**
     * FR-6: joins the lobby with a normalised nickname ({@link #normaliseNickname}), unique case-insensitively
     * ({@link Locale#ROOT}).
     */
    public Result<String> join(String nickname) {
        if (phase != Phase.LOBBY) {
            return Result.err(ErrorCode.GAME_ALREADY_STARTED);
        }
        Optional<String> normalised = normaliseNickname(nickname);
        if (normalised.isEmpty()) {
            return Result.err(ErrorCode.INVALID_PAYLOAD);
        }
        String trimmed = normalised.get();
        String key = nicknameKey(trimmed);
        if (players.values().stream().anyMatch(p -> nicknameKey(p.nickname).equals(key))) {
            return Result.err(ErrorCode.NICKNAME_TAKEN);
        }
        if (players.size() >= maxPlayers) {
            return Result.err(ErrorCode.ROOM_FULL);
        }
        String id = idGenerator.get();
        players.put(id, new Player(id, trimmed));
        changed();
        return Result.ok(id);
    }

    /** FR-7: removes a player from the lobby. */
    public Result<Unit> kick(String playerId) {
        if (phase != Phase.LOBBY) {
            return Result.err(ErrorCode.INVALID_STATE);
        }
        if (players.remove(playerId) == null) {
            return Result.err(ErrorCode.INVALID_PAYLOAD);
        }
        changed();
        return Result.ok();
    }

    public boolean hasPlayer(String playerId) {
        return players.containsKey(playerId);
    }

    /**
     * The connection epoch of a player: 1 after joining, +1 on every {@link #reconnect}. Empty for an unknown player.
     *
     * <p>Why: instances are stateless and sockets are local (ADR-0011). After a player moved to another instance, the
     * close of the old socket on the first instance arrives in no particular order with the rejoin; the epoch tells a
     * stale "disconnected" from a real one (review R6).
     */
    public OptionalLong epochOf(String playerId) {
        Player player = players.get(playerId);
        return player == null ? OptionalLong.empty() : OptionalLong.of(player.epoch);
    }

    /**
     * FR-16: a player resumed on a new connection: connected, with a new epoch that the old connection does not have.
     *
     * @return the new epoch; empty for an unknown (kicked) player
     */
    public OptionalLong reconnect(String playerId) {
        Player player = players.get(playerId);
        if (player == null) {
            return OptionalLong.empty();
        }
        player.epoch++;
        changed();
        setConnected(playerId, true);
        return OptionalLong.of(player.epoch);
    }

    /**
     * {@link #setConnected(String, boolean)} on behalf of the connection of {@code epoch}; ignored when the player has
     * reconnected since (a newer epoch), so a late close of an old socket cannot mark an active player offline.
     *
     * @return true if this change ended the round
     */
    public boolean setConnected(String playerId, boolean connected, long epoch) {
        Player player = players.get(playerId);
        if (player == null || epoch < player.epoch) {
            return false;
        }
        return setConnected(playerId, connected);
    }

    /**
     * FR-16: marks a player (dis)connected. Disconnected players do not block the auto-reveal (FR-11).
     *
     * @return true if this change ended the round because every connected player has now answered
     */
    public boolean setConnected(String playerId, boolean connected) {
        Player player = players.get(playerId);
        if (player == null || player.connected == connected) {
            return false;
        }
        player.connected = connected;
        changed();
        return closeRoundIfEveryoneAnswered();
    }

    /** FR-8: starts the first question; needs at least one player. */
    public Result<Unit> start() {
        if (phase != Phase.LOBBY) {
            return Result.err(ErrorCode.INVALID_STATE);
        }
        if (players.isEmpty()) {
            return Result.err(ErrorCode.NO_PLAYERS);
        }
        startQuestion(0);
        return Result.ok();
    }

    /**
     * FR-10 + NFR-10: records an answer.
     *
     * <p>{@code effective elapsed = clamp(now - startedAt - compensation, 0, limit)}; the answer is accepted iff
     * {@code now - compensation <= roundEndsAt + LATE_GRACE}. The compensation is clamped to {@code [0, MAX]} here as
     * well, so a buggy or hostile caller cannot buy more than {@link LatencyCompensation#MAX}.
     *
     * <p>Check order: phase, question index, choice range, unknown player, already answered, too late.
     */
    public Result<Unit> answer(String playerId, int questionIndex, int choiceIndex, Duration compensation) {
        if (phase != Phase.QUESTION) {
            return Result.err(ErrorCode.INVALID_STATE);
        }
        if (questionIndex != this.questionIndex) {
            return Result.err(ErrorCode.WRONG_QUESTION);
        }
        Question question = currentQuestion();
        if (choiceIndex < 0 || choiceIndex >= question.choices().size()) {
            return Result.err(ErrorCode.INVALID_PAYLOAD);
        }
        Player player = players.get(playerId);
        if (player == null) {
            return Result.err(ErrorCode.INVALID_PAYLOAD);
        }
        if (player.answers.containsKey(questionIndex)) {
            return Result.err(ErrorCode.ALREADY_ANSWERED);
        }
        Duration forgiven = LatencyCompensation.clampToRange(compensation);
        Instant now = clock.instant();
        Instant latestAccepted = roundEndsAt().orElseThrow().plus(LatencyCompensation.LATE_GRACE);
        if (now.minus(forgiven).isAfter(latestAccepted)) {
            return Result.err(ErrorCode.TOO_LATE);
        }
        Duration elapsed = Duration.between(startedAt(), now).minus(forgiven);
        long elapsedMs = Math.clamp(elapsed.toMillis(), 0L, question.timeLimit().toMillis());
        player.answers.put(questionIndex, new AnswerSnapshot(choiceIndex, elapsedMs));
        changed();
        closeRoundIfEveryoneAnswered();
        return Result.ok();
    }

    /**
     * Host "next": QUESTION -> REVEAL (ends the round early), REVEAL -> LEADERBOARD or FINISHED, LEADERBOARD -> QUESTION.
     *
     * <p>The host names the screen it is looking at ({@code expectedPhase}, {@code expectedQuestionIndex}). A click that
     * raced an auto-reveal or a deadline would otherwise advance from the state the host never saw and skip the reveal
     * screen (FR-12, review R8), so a command for any other state is refused with {@code INVALID_STATE}.
     */
    public Result<Unit> next(Phase expectedPhase, int expectedQuestionIndex) {
        if (expectedPhase != phase || expectedQuestionIndex != questionIndex) {
            return Result.err(ErrorCode.INVALID_STATE);
        }
        switch (phase) {
            case QUESTION -> closeRound();
            case REVEAL -> {
                phase = isLastQuestion() ? Phase.FINISHED : Phase.LEADERBOARD;
                changed();
            }
            case LEADERBOARD -> startQuestion(questionIndex + 1);
            case LOBBY, FINISHED -> {
                return Result.err(ErrorCode.INVALID_STATE);
            }
        }
        return Result.ok();
    }

    /**
     * Closes the round once the clock reaches {@link #roundDeadline()}. Idempotent, so duplicate deadline events from
     * several instances are harmless (ADR-0011).
     *
     * @return true if this call closed the round
     */
    public boolean tick() {
        Optional<Instant> deadline = roundDeadline();
        if (deadline.isEmpty() || clock.instant().isBefore(deadline.get())) {
            return false;
        }
        closeRound();
        return true;
    }

    // ---- projections ------------------------------------------------------------------------------------------------

    /** The host's snapshot (ADR-0004). The key is only present in {@code reveal}, i.e. in the REVEAL phase. */
    public HostView hostView() {
        Optional<Question> shown = shownQuestion();
        HostQuestion hostQuestion = shown.map(q -> new HostQuestion(
                        q.text(), q.choices(), q.timeLimitSec(), startedAt().toEpochMilli(), endsAtMillis(q)))
                .orElse(null);
        RevealInfo reveal = phase == Phase.REVEAL
                ? new RevealInfo(currentQuestion().correctIndex(), choiceCounts(currentQuestion()))
                : null;
        return new HostView(
                HostView.ROLE,
                pin,
                phase,
                quiz.title(),
                clock.millis(),
                players.values().stream().map(Player::toSummary).toList(),
                questionIndex,
                quiz.questions().size(),
                hostQuestion,
                answeredCount(),
                reveal,
                leaderboard(),
                analytics().orElse(null));
    }

    /**
     * One player's snapshot (ADR-0004). NFR-1: the question is projected without key or choice texts and
     * {@code lastResult} is null while a round runs.
     *
     * @throws IllegalArgumentException for an unknown (or kicked) player: callers must check {@link #hasPlayer}
     */
    public PlayerView playerView(String playerId) {
        Player player = players.get(playerId);
        if (player == null) {
            throw new IllegalArgumentException("unknown player " + playerId);
        }
        PlayerQuestion playerQuestion = shownQuestion()
                .map(q -> new PlayerQuestion(
                        q.text(), q.choices().size(), q.timeLimitSec(), startedAt().toEpochMilli(), endsAtMillis(q)))
                .orElse(null);
        Integer rank = phase == Phase.LOBBY ? null : rankOf(playerId);
        Integer myAnswer = questionIndex < 0
                ? null
                : Optional.ofNullable(player.answers.get(questionIndex))
                        .map(AnswerSnapshot::choiceIndex)
                        .orElse(null);
        return new PlayerView(
                PlayerView.ROLE,
                pin,
                phase,
                quiz.title(),
                clock.millis(),
                player.id,
                player.nickname,
                player.score,
                rank,
                players.size(),
                questionIndex,
                quiz.questions().size(),
                playerQuestion,
                myAnswer,
                lastResult(player).orElse(null));
    }

    /** FR-18: item analysis over the players still in the room; present only in FINISHED. */
    public Optional<GameAnalytics> analytics() {
        if (phase != Phase.FINISHED) {
            return Optional.empty();
        }
        List<ItemAnalysis.Participant> participants = players.values().stream()
                .map(Player::toParticipant)
                .toList();
        return Optional.of(ItemAnalysis.analyze(quiz.questions(), participants));
    }

    // ---- internals --------------------------------------------------------------------------------------------------

    private void changed() {
        version++;
    }

    private Question currentQuestion() {
        return quiz.questions().get(questionIndex);
    }

    private Instant startedAt() {
        return questionStartedAt.orElseThrow();
    }

    private long endsAtMillis(Question question) {
        return startedAt().plus(question.timeLimit()).toEpochMilli();
    }

    private boolean isLastQuestion() {
        return questionIndex >= quiz.questions().size() - 1;
    }

    /** The question is visible in QUESTION and REVEAL only. */
    private Optional<Question> shownQuestion() {
        return phase == Phase.QUESTION || phase == Phase.REVEAL ? Optional.of(currentQuestion()) : Optional.empty();
    }

    private void startQuestion(int index) {
        questionIndex = index;
        questionStartedAt = Optional.of(clock.instant());
        phase = Phase.QUESTION;
        changed();
    }

    /** FR-11: auto-reveal once every connected player answered; never for an empty (all disconnected) room. */
    private boolean closeRoundIfEveryoneAnswered() {
        if (phase != Phase.QUESTION) {
            return false;
        }
        List<Player> connected = players.values().stream().filter(p -> p.connected).toList();
        if (connected.isEmpty() || !connected.stream().allMatch(p -> p.answers.containsKey(questionIndex))) {
            return false;
        }
        closeRound();
        return true;
    }

    /** FR-13: awards the points of the running round and moves to REVEAL. */
    private void closeRound() {
        Question question = currentQuestion();
        for (Player player : players.values()) {
            AnswerSnapshot answer = player.answers.get(questionIndex);
            boolean correct = answer != null && answer.choiceIndex() == question.correctIndex();
            player.streak = correct ? player.streak + 1 : 0;
            player.score += pointsFor(question, answer, player.streak);
        }
        phase = Phase.REVEAL;
        changed();
    }

    private static int pointsFor(Question question, AnswerSnapshot answer, int streakAfterRound) {
        if (answer == null) {
            return 0;
        }
        boolean correct = answer.choiceIndex() == question.correctIndex();
        return Scoring.points(correct, Duration.ofMillis(answer.elapsedMs()), question.timeLimit(), streakAfterRound);
    }

    /**
     * The outcome of the last closed round, derived from the stored answer and streak (so it needs no extra state in
     * the snapshot). Present in REVEAL, LEADERBOARD and FINISHED only.
     */
    private Optional<AnswerResult> lastResult(Player player) {
        if (phase != Phase.REVEAL && phase != Phase.LEADERBOARD && phase != Phase.FINISHED) {
            return Optional.empty();
        }
        Question question = currentQuestion();
        AnswerSnapshot answer = player.answers.get(questionIndex);
        boolean correct = answer != null && answer.choiceIndex() == question.correctIndex();
        Long responseTimeMs = answer == null ? null : answer.elapsedMs();
        return Optional.of(new AnswerResult(
                correct, pointsFor(question, answer, player.streak), player.streak, question.correctIndex(), responseTimeMs));
    }

    private int answeredCount() {
        return questionIndex < 0
                ? 0
                : (int) players.values().stream().filter(p -> p.answers.containsKey(questionIndex)).count();
    }

    private List<Integer> choiceCounts(Question question) {
        int[] counts = new int[question.choices().size()];
        for (Player player : players.values()) {
            AnswerSnapshot answer = player.answers.get(questionIndex);
            if (answer != null) {
                counts[answer.choiceIndex()]++;
            }
        }
        return IntStream.of(counts).boxed().toList();
    }

    /**
     * FR-14: score desc, then nickname in code point order; competition ranking (1, 1, 3).
     *
     * <p>Memoised per {@link #version}: every state change bumps the version, so a cached ranking can never be stale.
     * Without it, projecting one view per player recomputed the full sort per player (O(N² log N) per event), which the
     * 1000-player load test exposed (docs/ai-log/06).
     */
    private List<LeaderboardEntry> leaderboard() {
        if (leaderboardCache != null && leaderboardCacheVersion == version) {
            return leaderboardCache;
        }
        leaderboardCache = computeLeaderboard();
        leaderboardRanks = new HashMap<>();
        for (LeaderboardEntry entry : leaderboardCache) {
            leaderboardRanks.put(entry.playerId(), entry.rank());
        }
        leaderboardCacheVersion = version;
        return leaderboardCache;
    }

    private List<LeaderboardEntry> computeLeaderboard() {
        List<Player> sorted = players.values().stream()
                .sorted(Comparator.comparingInt((Player p) -> p.score).reversed()
                        .thenComparing(p -> p.nickname, CODE_POINT_ORDER))
                .toList();
        List<LeaderboardEntry> entries = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            Player player = sorted.get(i);
            int rank = i > 0 && entries.get(i - 1).score() == player.score ? entries.get(i - 1).rank() : i + 1;
            entries.add(new LeaderboardEntry(player.id, player.nickname, player.score, rank));
        }
        return List.copyOf(entries);
    }

    private Integer rankOf(String playerId) {
        leaderboard();
        return Objects.requireNonNull(leaderboardRanks.get(playerId), "rank of a known player");
    }

    /**
     * The nickname as it is stored and shown, or empty if it is not acceptable (review R11).
     *
     * <ol>
     *   <li>NFKC, so full-width and other compatibility forms collapse into the plain ones they look like;
     *   <li>{@link String#strip()};
     *   <li>no control, format, private-use, surrogate or line/paragraph separator characters (this covers the bidi
     *       controls such as U+202E and zero-width characters such as U+200B), and none of the fillers that render
     *       as nothing (Hangul fillers U+3164, U+115F, U+1160, U+FFA0, braille blank U+2800, U+17B4/U+17B5);
     *   <li>at least one letter or digit, so a name cannot be made of spaces, marks or symbols only;
     *   <li>1 to {@value #MAX_NICKNAME_LENGTH} code points.
     * </ol>
     *
     * <p>Lookalikes from other scripts (Cyrillic "о" for Latin "o") still pass: telling them apart needs a confusables
     * table, which is not worth it for a classroom game; the host can kick an impostor (FR-7).
     */
    static Optional<String> normaliseNickname(String nickname) {
        if (nickname == null) {
            return Optional.empty();
        }
        String normalised = Normalizer.normalize(nickname, Normalizer.Form.NFKC).strip();
        int length = normalised.codePointCount(0, normalised.length());
        if (length < 1 || length > MAX_NICKNAME_LENGTH) {
            return Optional.empty();
        }
        boolean hasLetterOrDigit = false;
        for (int i = 0; i < normalised.length(); ) {
            int cp = normalised.codePointAt(i);
            if (isInvisibleOrControl(cp)) {
                return Optional.empty();
            }
            hasLetterOrDigit |= Character.isLetterOrDigit(cp);
            i += Character.charCount(cp);
        }
        return hasLetterOrDigit ? Optional.of(normalised) : Optional.empty();
    }

    private static boolean isInvisibleOrControl(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL,
                    Character.FORMAT,
                    Character.PRIVATE_USE,
                    Character.SURROGATE,
                    Character.UNASSIGNED,
                    Character.LINE_SEPARATOR,
                    Character.PARAGRAPH_SEPARATOR -> true;
            default -> INVISIBLE_FILLERS.contains(codePoint);
        };
    }

    private static String nicknameKey(String nickname) {
        return nickname.toLowerCase(Locale.ROOT);
    }

    /** Mutable per-player state, private to the room. */
    private static final class Player {
        private final String id;
        private final String nickname;
        private final Map<Integer, AnswerSnapshot> answers;
        private int score;
        private int streak;
        private boolean connected;
        private long epoch;

        Player(String id, String nickname) {
            this.id = id;
            this.nickname = nickname;
            this.answers = new HashMap<>();
            this.connected = true;
            this.epoch = 1;
        }

        static Player from(PlayerSnapshot snapshot) {
            Player player = new Player(snapshot.id(), snapshot.nickname());
            player.answers.putAll(snapshot.answers());
            player.score = snapshot.score();
            player.streak = snapshot.streak();
            player.connected = snapshot.connected();
            player.epoch = snapshot.epoch();
            return player;
        }

        PlayerSnapshot toSnapshot() {
            return new PlayerSnapshot(id, nickname, score, streak, connected, epoch, answers);
        }

        PlayerSummary toSummary() {
            return new PlayerSummary(id, nickname, score, connected);
        }

        ItemAnalysis.Participant toParticipant() {
            Map<Integer, ItemAnalysis.Response> responses = new HashMap<>();
            answers.forEach((index, answer) ->
                    responses.put(index, new ItemAnalysis.Response(answer.choiceIndex(), answer.elapsedMs())));
            return new ItemAnalysis.Participant(id, responses);
        }
    }
}
