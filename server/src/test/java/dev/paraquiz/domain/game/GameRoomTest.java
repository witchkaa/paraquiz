package dev.paraquiz.domain.game;

import static dev.paraquiz.domain.TestGames.PIN;
import static dev.paraquiz.domain.TestGames.lobby;
import static dev.paraquiz.domain.TestGames.ok;
import static dev.paraquiz.domain.TestGames.started;
import static dev.paraquiz.domain.TestQuizzes.START_MS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.TestGames;
import dev.paraquiz.domain.TestGames.Game;
import dev.paraquiz.domain.TestQuizzes;
import dev.paraquiz.domain.view.AnswerResult;
import dev.paraquiz.domain.view.HostQuestion;
import dev.paraquiz.domain.view.HostView;
import dev.paraquiz.domain.view.LeaderboardEntry;
import dev.paraquiz.domain.view.PlayerQuestion;
import dev.paraquiz.domain.view.PlayerSummary;
import dev.paraquiz.domain.view.PlayerView;
import dev.paraquiz.domain.view.RevealInfo;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Port of the v1 TypeScript game-room spec plus the v2 additions (latency compensation, deadline, analytics).
 * Quiz fixture (TestQuizzes.sample): Q0 4 choices correct 1 / 10 s, Q1 2 choices correct 0 / 20 s, Q2 3 choices correct 2 / 10 s.
 */
class GameRoomTest {

    private static final Duration Q0_LIMIT = Duration.ofSeconds(10);
    private static final long Q0_LIMIT_MS = 10_000;
    private static final int Q0_CORRECT = 1;
    private static final int Q0_WRONG = 0;
    private static final Duration GRACE = LatencyCompensation.LATE_GRACE;
    private static final Duration MAX_COMP = LatencyCompensation.MAX;

    private static Result<?> err(ErrorCode code) {
        return Result.err(code);
    }

    private static List<String> nicknames(HostView view) {
        return view.players().stream().map(PlayerSummary::nickname).toList();
    }

    private static List<String> nickRank(HostView view) {
        return view.leaderboard().stream().map(e -> e.nickname() + ":" + e.rank()).toList();
    }

    // ------------------------------------------------------------------------------------------------------------

    @Nested
    class FR5RoomCreation {

        @Test
        void exposesThePinAndStartsInTheLobby() {
            Game game = TestGames.builder().pin("654321").build();
            assertThat(game.room().pin()).isEqualTo("654321");
            assertThat(game.room().phase()).isEqualTo(Phase.LOBBY);
            assertThat(game.room().roundEndsAt()).isEmpty();
            assertThat(game.room().roundDeadline()).isEmpty();
        }

        @Test
        void hostViewInTheLobbyHasPinTitleNoQuestionAndQuestionIndexMinusOne() {
            Game game = TestGames.builder().pin("654321").players("Alice").build();
            HostView view = game.room().hostView();
            assertThat(view.pin()).isEqualTo("654321");
            assertThat(view.phase()).isEqualTo(Phase.LOBBY);
            assertThat(view.quizTitle()).isEqualTo(TestQuizzes.sample().title());
            assertThat(view.totalQuestions()).isEqualTo(3);
            assertThat(view.questionIndex()).isEqualTo(-1);
            assertThat(view.question()).isNull();
            assertThat(view.reveal()).isNull();
            assertThat(view.answeredCount()).isZero();
            assertThat(view.serverNow()).isEqualTo(game.clock().millis());
        }
    }

    @Nested
    class FR6Join {

        @Test
        void returnsTheGeneratedPlayerIdAndShowsThePlayerInTheHostLobby() {
            Game game = lobby();
            String playerId = ok(game.room().join("Alice"));
            assertThat(playerId).isEqualTo("id-1");
            assertThat(game.room().hasPlayer(playerId)).isTrue();
            assertThat(game.room().hostView().players())
                    .containsExactly(new PlayerSummary("id-1", "Alice", 0, true));
        }

        @Test
        void trimsTheNickname() {
            Game game = lobby();
            ok(game.room().join("  Alice  "));
            assertThat(nicknames(game.room().hostView())).containsExactly("Alice");
        }

        @Test
        void rejectsADuplicateNickname() {
            Game game = lobby("Alice");
            assertThat(game.room().join("Alice")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
        }

        @Test
        void treatsNicknamesAsCaseInsensitivelyUnique() {
            Game game = lobby("Alice");
            assertThat(game.room().join("aLICE")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
        }

        @Test
        void comparesNicknamesAfterTrimming() {
            Game game = lobby("Alice");
            assertThat(game.room().join("  alice ")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
        }

        @Test
        void uniquenessUsesLocaleRootNotTheDefaultLocale() {
            Locale previous = Locale.getDefault();
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            try {
                // In Turkish, "I".toLowerCase() is dotless "ı", which would make "I" and "i" look different.
                Game game = lobby("I");
                assertThat(game.room().join("i")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
                assertThat(game.room().join("TITLE").isOk()).isTrue();
                assertThat(game.room().join("title")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
            } finally {
                Locale.setDefault(previous);
            }
        }

        @Test
        void doesNotAddAPlayerWhenTheJoinIsRejected() {
            Game game = lobby("Alice");
            game.room().join("alice");
            assertThat(game.room().hostView().players()).hasSize(1);
            assertThat(game.room().hasPlayer("id-2")).isFalse();
        }

        @Test
        void allowsDifferentNicknames() {
            Game game = lobby("Alice");
            assertThat(game.room().join("Alicia").isOk()).isTrue();
        }

        @Test
        void rejectsJoinsOnceTheGameHasStarted() {
            Game game = started();
            assertThat(game.room().join("Carol")).isEqualTo(err(ErrorCode.GAME_ALREADY_STARTED));
        }

        @Test
        void rejectsAnAlreadyTakenNicknameAfterStartAsGameAlreadyStarted() {
            Game game = started();
            assertThat(game.room().join("Alice")).isEqualTo(err(ErrorCode.GAME_ALREADY_STARTED));
        }

        @Test
        void rejectsJoinsInEveryNonLobbyPhase() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.nextOk(); // reveal
            assertThat(game.room().join("Late1")).isEqualTo(err(ErrorCode.GAME_ALREADY_STARTED));
            game.nextOk(); // finished (last question)
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            assertThat(game.room().join("Late2")).isEqualTo(err(ErrorCode.GAME_ALREADY_STARTED));
        }

        @Test
        void rejectsJoinsInTheLeaderboardPhase() {
            Game game = started();
            game.nextOk();
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.LEADERBOARD);
            assertThat(game.room().join("Late")).isEqualTo(err(ErrorCode.GAME_ALREADY_STARTED));
        }

        @Test
        void enforcesTheConfiguredMaxPlayers() {
            Game game = TestGames.builder().maxPlayers(2).players("A", "B").build();
            assertThat(game.room().join("C")).isEqualTo(err(ErrorCode.ROOM_FULL));
            assertThat(game.room().hostView().players()).hasSize(2);
        }

        @Test
        void holdsAThousandPlayersAndRejectsTheThousandAndFirst() {
            Game game = lobby();
            for (int i = 0; i < 1000; i++) {
                assertThat(game.room().join("player-" + i).isOk()).isTrue();
            }
            assertThat(game.room().join("one-too-many")).isEqualTo(err(ErrorCode.ROOM_FULL));
        }

        @Test
        void aFullRoomStillReportsADuplicateNicknameAsTaken() {
            Game game = TestGames.builder().maxPlayers(1).players("A").build();
            assertThat(game.room().join("a")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
        }

        @Test
        void freesASlotWhenAPlayerIsKicked() {
            Game game = TestGames.builder().maxPlayers(1).players("A").build();
            ok(game.room().kick(game.id(0)));
            assertThat(game.room().join("B").isOk()).isTrue();
        }
    }

    /** Review R11: nicknames that are invisible, reorder the leaderboard or impersonate by formatting are refused. */
    @Nested
    class FR6NicknameHygiene {

        @Test
        void refusesInvisibleReorderingAndSymbolOnlyNames() {
            Map<String, String> refused = new LinkedHashMap<>();
            refused.put("Bob\u200B", "zero-width space (Cf)");
            refused.put("\u200B", "only a zero-width space");
            refused.put("\u3164", "Hangul filler, a letter that renders as nothing");
            refused.put("\u115F\u1160", "Hangul choseong and jungseong fillers");
            refused.put("\u2800", "braille blank");
            refused.put("abc\u202Edef", "right-to-left override (bidi control)");
            refused.put("\u2066Bob\u2069", "bidi isolate controls");
            refused.put("Bob\u0007", "control character (Cc)");
            refused.put("\uE000Bob", "private use (Co)");
            refused.put("Bob\u2028x", "line separator");
            refused.put("!!!", "no letter or digit");
            refused.put("\u0301\u0301", "combining marks only");
            refused.put("\u3000\u3000", "ideographic spaces only (NFKC turns them into spaces)");
            refused.put("123456789012345678901", "21 code points");
            Game game = lobby();
            refused.forEach((nickname, why) ->
                    assertThat(game.room().join(nickname)).as(why).isEqualTo(err(ErrorCode.INVALID_PAYLOAD)));
            assertThat(game.room().hostView().players()).isEmpty();
        }

        @Test
        void normalisesCompatibilityFormsWithNfkcSoLookalikesCollide() {
            Game game = lobby();
            assertThat(nicknameOf(game, "\uFF22\uFF4F\uFF42")).isEqualTo("Bob"); // full-width "Ｂｏｂ"
            assertThat(game.room().join("bob")).isEqualTo(err(ErrorCode.NICKNAME_TAKEN));
            assertThat(nicknameOf(game, "\u2460x")).isEqualTo("1x"); // circled digit one
        }

        @Test
        void acceptsOrdinaryNamesInAnyScriptWithEmojiAndDigits() {
            Game game = lobby();
            assertThat(nicknameOf(game, "Олена")).isEqualTo("Олена");
            assertThat(nicknameOf(game, "김민준")).isEqualTo("김민준");
            assertThat(nicknameOf(game, "Ann \u2764\uFE0F")).isEqualTo("Ann \u2764\uFE0F");
            assertThat(nicknameOf(game, "7")).isEqualTo("7");
            assertThat(nicknameOf(game, "  José  ")).isEqualTo("José");
        }

        private String nicknameOf(Game game, String nickname) {
            String id = ok(game.room().join(nickname));
            return game.room().hostView().players().stream()
                    .filter(p -> p.id().equals(id))
                    .findFirst()
                    .orElseThrow()
                    .nickname();
        }
    }

    @Nested
    class FR7Kick {

        @Test
        void removesThePlayerFromTheLobby() {
            Game game = lobby("Alice", "Bob");
            ok(game.room().kick(game.id(0)));
            assertThat(game.room().hasPlayer(game.id(0))).isFalse();
            assertThat(nicknames(game.room().hostView())).containsExactly("Bob");
        }

        @Test
        void rejectsAnUnknownPlayerWithInvalidPayload() {
            Game game = lobby("Alice");
            assertThat(game.room().kick("nobody")).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
        }

        @Test
        void rejectsKickingTheSamePlayerTwice() {
            Game game = lobby("Alice");
            ok(game.room().kick(game.id(0)));
            assertThat(game.room().kick(game.id(0))).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
        }

        @Test
        void rejectsKickAfterTheGameHasStarted() {
            Game game = started();
            assertThat(game.room().kick(game.id(0))).isEqualTo(err(ErrorCode.INVALID_STATE));
            assertThat(game.room().hasPlayer(game.id(0))).isTrue();
        }

        @Test
        void freesTheNicknameOfAKickedPlayer() {
            Game game = lobby("Alice");
            ok(game.room().kick(game.id(0)));
            assertThat(game.room().join("alice").isOk()).isTrue();
        }

        @Test
        void makesPlayerViewThrowForTheKickedPlayer() {
            Game game = lobby("Alice");
            ok(game.room().kick(game.id(0)));
            assertThatThrownBy(() -> game.room().playerView(game.id(0))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class FR8Start {

        @Test
        void rejectsStartWithoutPlayersWithNoPlayers() {
            Game game = lobby();
            assertThat(game.room().start()).isEqualTo(err(ErrorCode.NO_PLAYERS));
            assertThat(game.room().phase()).isEqualTo(Phase.LOBBY);
        }

        @Test
        void rejectsStartAfterAllPlayersWereKicked() {
            Game game = lobby("Alice");
            ok(game.room().kick(game.id(0)));
            assertThat(game.room().start()).isEqualTo(err(ErrorCode.NO_PLAYERS));
        }

        @Test
        void movesToQuestionZeroWithASinglePlayer() {
            Game game = lobby("Alice");
            ok(game.room().start());
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.room().hostView().questionIndex()).isZero();
        }

        @Test
        void rejectsASecondStartWithInvalidState() {
            Game game = started();
            assertThat(game.room().start()).isEqualTo(err(ErrorCode.INVALID_STATE));
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void setsStartedAtFromTheClockAndEndsAtFromTheTimeLimit() {
            Game game = lobby("Alice");
            game.advanceMillis(5_000);
            ok(game.room().start());
            HostQuestion question = game.room().hostView().question();
            assertThat(question.startedAt()).isEqualTo(START_MS + 5_000);
            assertThat(question.endsAt()).isEqualTo(START_MS + 5_000 + Q0_LIMIT_MS);
            assertThat(question.timeLimitSec()).isEqualTo(10);
            assertThat(game.room().roundEndsAt()).contains(Instant.ofEpochMilli(START_MS + 5_000 + Q0_LIMIT_MS));
        }
    }

    @Nested
    class FR9QuestionViews {

        @Test
        void hostSeesTheQuestionTextChoicesAndTiming() {
            Game game = started();
            HostView view = game.room().hostView();
            assertThat(view.phase()).isEqualTo(Phase.QUESTION);
            assertThat(view.question())
                    .isEqualTo(new HostQuestion("Q0?", List.of("a", "b", "c", "d"), 10, START_MS, START_MS + Q0_LIMIT_MS));
            assertThat(view.reveal()).isNull();
        }

        @Test
        void playerSeesOnlyTextChoicesCountAndTiming() {
            Game game = started();
            PlayerView view = game.player(0).view();
            assertThat(view.phase()).isEqualTo(Phase.QUESTION);
            assertThat(view.question()).isEqualTo(new PlayerQuestion("Q0?", 4, 10, START_MS, START_MS + Q0_LIMIT_MS));
        }

        @Test
        void playerViewCarriesIdentityTotalsAndScore() {
            Game game = started();
            PlayerView view = game.player(1).view();
            assertThat(view.pin()).isEqualTo(PIN);
            assertThat(view.playerId()).isEqualTo(game.id(1));
            assertThat(view.nickname()).isEqualTo("Bob");
            assertThat(view.score()).isZero();
            assertThat(view.totalPlayers()).isEqualTo(2);
            assertThat(view.questionIndex()).isZero();
            assertThat(view.totalQuestions()).isEqualTo(3);
            assertThat(view.quizTitle()).isEqualTo(TestQuizzes.sample().title());
        }

        @Test
        void playerViewInTheLobbyHasNoQuestionAndRankNull() {
            Game game = lobby("Alice");
            PlayerView view = game.player(0).view();
            assertThat(view.phase()).isEqualTo(Phase.LOBBY);
            assertThat(view.question()).isNull();
            assertThat(view.rank()).isNull();
            assertThat(view.questionIndex()).isEqualTo(-1);
            assertThat(view.myAnswer()).isNull();
            assertThat(view.totalPlayers()).isEqualTo(1);
        }

        @Test
        void playersStartTheFirstRoundTiedAtRank1() {
            Game game = started();
            assertThat(game.player(0).view().rank()).isEqualTo(1);
            assertThat(game.player(1).view().rank()).isEqualTo(1);
        }

        @Test
        void playerViewThrowsForAnUnknownPlayer() {
            Game game = started();
            assertThatThrownBy(() -> game.room().playerView("nobody")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class FR10AnswerValidation {

        @Test
        void rejectsAnswersInTheLobbyWithInvalidState() {
            Game game = lobby("Alice");
            assertThat(game.answer(0, 0, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
        }

        @Test
        void rejectsAnswersDuringRevealWithInvalidState() {
            Game game = started();
            game.nextOk();
            assertThat(game.answer(0, 0, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
        }

        @Test
        void rejectsAnswersDuringLeaderboardWithInvalidState() {
            Game game = started();
            game.nextOk();
            game.nextOk();
            assertThat(game.answer(0, 0, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
        }

        @Test
        void rejectsAnswersInTheFinishedPhaseWithInvalidState() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.nextOk();
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            assertThat(game.answer(0, 0, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
        }

        @Test
        void rejectsAnAnswerForAFutureQuestionWithWrongQuestion() {
            Game game = started();
            assertThat(game.answer(0, 1, 0)).isEqualTo(err(ErrorCode.WRONG_QUESTION));
        }

        @Test
        void rejectsAnAnswerForAPreviousQuestionWithWrongQuestion() {
            Game game = started();
            game.nextOk(); // question -> reveal
            game.nextQuestion(); // reveal -> leaderboard -> question 1
            assertThat(game.room().hostView().questionIndex()).isEqualTo(1);
            assertThat(game.answer(0, 0, 0)).isEqualTo(err(ErrorCode.WRONG_QUESTION));
        }

        @Test
        void rejectsAChoiceIndexEqualToChoicesLengthWithInvalidPayload() {
            Game game = started();
            assertThat(game.answer(0, 0, 4)).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
        }

        @Test
        void rejectsANegativeChoiceIndexWithInvalidPayload() {
            Game game = started();
            assertThat(game.answer(0, 0, -1)).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
        }

        @Test
        void validatesTheChoiceIndexAgainstTheCurrentQuestion() {
            Game game = started();
            game.nextQuestion();
            game.nextOk(); // question 1 has 2 choices
            assertThat(game.room().hostView().questionIndex()).isEqualTo(1);
            assertThat(game.answer(0, 1, 2)).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
            assertThat(game.answer(0, 1, 1).isOk()).isTrue();
        }

        @Test
        void acceptsTheHighestValidChoiceIndex() {
            Game game = started();
            assertThat(game.answer(0, 0, 3).isOk()).isTrue();
        }

        @Test
        void rejectsAnUnknownPlayerWithInvalidPayload() {
            Game game = started();
            assertThat(game.room().answer("nobody", 0, 0, Duration.ZERO)).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
            assertThat(game.room().hostView().answeredCount()).isZero();
        }

        @Test
        void rejectsASecondAnswerWithAlreadyAnsweredEvenWithADifferentChoice() {
            Game game = started();
            game.answerOk(0, 0, Q0_WRONG);
            assertThat(game.answer(0, 0, Q0_CORRECT)).isEqualTo(err(ErrorCode.ALREADY_ANSWERED));
        }

        @Test
        void keepsTheFirstAnswerAfterARejectedSecondOne() {
            Game game = started();
            game.answerOk(0, 0, 2);
            game.answer(0, 0, 3);
            assertThat(game.player(0).view().myAnswer()).isEqualTo(2);
        }

        @Test
        void recordsMyAnswerAndAnsweredCount() {
            Game game = started();
            assertThat(game.player(0).view().myAnswer()).isNull();
            game.answerOk(0, 0, 2);
            assertThat(game.player(0).view().myAnswer()).isEqualTo(2);
            assertThat(game.player(1).view().myAnswer()).isNull();
            assertThat(game.room().hostView().answeredCount()).isEqualTo(1);
        }

        @Test
        void doesNotCountRejectedAnswers() {
            Game game = started();
            game.answer(0, 0, 9);
            game.answer(0, 5, 0);
            assertThat(game.room().hostView().answeredCount()).isZero();
            assertThat(game.player(0).view().myAnswer()).isNull();
        }

        @Test
        void resetsMyAnswerAndAnsweredCountForTheNextQuestion() {
            Game game = started();
            game.answerOk(0, 0, 0);
            game.answerOk(1, 0, 0); // auto reveal
            game.nextQuestion();
            assertThat(game.player(0).view().myAnswer()).isNull();
            assertThat(game.room().hostView().answeredCount()).isZero();
        }

        @Test
        void checkOrderPhaseComesBeforeEverythingElse() {
            Game game = lobby("Alice");
            // lobby + unknown player + wrong question + bad choice: the phase wins
            assertThat(game.room().answer("nobody", 7, 99, Duration.ZERO)).isEqualTo(err(ErrorCode.INVALID_STATE));
        }

        @Test
        void checkOrderQuestionIndexComesBeforeChoiceRangeAndPlayer() {
            Game game = started();
            assertThat(game.room().answer("nobody", 1, 99, Duration.ZERO)).isEqualTo(err(ErrorCode.WRONG_QUESTION));
            assertThat(game.answer(0, 1, 99)).isEqualTo(err(ErrorCode.WRONG_QUESTION));
        }

        @Test
        void checkOrderChoiceRangeComesBeforeAlreadyAnsweredAndTooLate() {
            Game game = started();
            game.answerOk(0, 0, 0);
            game.advance(Q0_LIMIT.plus(GRACE).plusMillis(1));
            // Alice already answered AND it is too late, but the choice is out of range
            assertThat(game.answer(0, 0, 99)).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
        }

        @Test
        void checkOrderUnknownPlayerComesBeforeTooLate() {
            Game game = started();
            game.advance(Q0_LIMIT.plus(GRACE).plusMillis(1));
            assertThat(game.room().answer("nobody", 0, 0, Duration.ZERO)).isEqualTo(err(ErrorCode.INVALID_PAYLOAD));
        }

        @Test
        void checkOrderAlreadyAnsweredComesBeforeTooLate() {
            Game game = started();
            game.answerOk(0, 0, 0);
            game.advance(Q0_LIMIT.plus(GRACE).plusMillis(1));
            assertThat(game.answer(0, 0, 0)).isEqualTo(err(ErrorCode.ALREADY_ANSWERED));
        }
    }

    @Nested
    class FR10LateAnswersUseTheInjectedClock {

        @Test
        void acceptsAnAnswerExactlyAtEndsAtPlusGrace() {
            Game game = started();
            game.advance(Q0_LIMIT.plus(GRACE));
            assertThat(game.answer(0, 0, Q0_CORRECT).isOk()).isTrue();
        }

        @Test
        void rejectsAnAnswerOneMsAfterEndsAtPlusGraceWithTooLate() {
            Game game = started();
            game.advance(Q0_LIMIT.plus(GRACE).plusMillis(1));
            assertThat(game.answer(0, 0, Q0_CORRECT)).isEqualTo(err(ErrorCode.TOO_LATE));
            assertThat(game.room().hostView().answeredCount()).isZero();
        }

        @Test
        void scoresAWithinGraceAnswerAsTheMinimum500() {
            Game game = started();
            game.advanceMillis(Q0_LIMIT_MS + 100);
            game.answerOk(0, 0, Q0_CORRECT);
            game.nextOk();
            assertThat(game.player(0).view().score()).isEqualTo(500);
        }

        @Test
        void measuresElapsedTimeFromStartedAtNotFromRoomCreation() {
            Game game = lobby("Alice", "Bob");
            game.advanceMillis(60_000);
            ok(game.room().start());
            game.advanceMillis(5_000);
            game.answerOk(0, 0, Q0_CORRECT);
            game.nextOk();
            assertThat(game.player(0).view().score()).isEqualTo(750);
        }
    }

    @Nested
    class FR11RoundEndsOnTimeoutOrWhenEveryoneAnswered {

        @Test
        void staysInQuestionWhileSomeoneHasNotAnswered() {
            Game game = started();
            game.answerOk(0, 0, 0);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.room().roundEndsAt()).contains(Instant.ofEpochMilli(START_MS + Q0_LIMIT_MS));
        }

        @Test
        void movesToRevealImmediatelyInsideAnswerWhenAllPlayersAnswered() {
            Game game = started();
            game.answerOk(0, 0, 0);
            game.answerOk(1, 0, 0);
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().roundEndsAt()).isEmpty();
            assertThat(game.room().roundDeadline()).isEmpty();
        }

        @Test
        void aDisconnectedPlayerDoesNotBlockTheAutoReveal() {
            Game game = started();
            game.room().setConnected(game.id(1), false);
            game.answerOk(0, 0, 0);
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void aReconnectedPlayerBlocksTheAutoRevealAgain() {
            Game game = started();
            game.room().setConnected(game.id(1), false);
            game.room().setConnected(game.id(1), true);
            game.answerOk(0, 0, 0);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void waitsForConnectedPlayersOnlyWhenSomeAreDisconnected() {
            Game game = started("Alice", "Bob", "Carol");
            game.room().setConnected(game.id(2), false);
            game.answerOk(0, 0, 0);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            game.answerOk(1, 0, 0);
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void everyoneDisconnectedNeverAutoRevealsAnEmptyRound() {
            Game game = started();
            game.room().setConnected(game.id(0), false);
            game.room().setConnected(game.id(1), false);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void roundDeadlineIsEndsAtPlusGracePlusMaxCompensationWhileInQuestion() {
            Game game = started();
            Instant endsAt = Instant.ofEpochMilli(START_MS + Q0_LIMIT_MS);
            assertThat(game.room().roundEndsAt()).contains(endsAt);
            assertThat(game.room().roundDeadline()).contains(endsAt.plus(GRACE).plus(MAX_COMP));
        }

        @Test
        void tickBeforeEndsAtDoesNothing() {
            Game game = started();
            game.advanceMillis(Q0_LIMIT_MS - 1);
            assertThat(game.room().tick()).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void tickAtExactlyEndsAtDoesNotCloseTheRoundBecauseTheDeadlineIsLater() {
            Game game = started();
            game.advance(Q0_LIMIT);
            assertThat(game.room().tick()).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void tickOneMsBeforeTheRoundDeadlineDoesNothing() {
            Game game = started();
            game.advance(Q0_LIMIT.plus(GRACE).plus(MAX_COMP).minusMillis(1));
            assertThat(game.room().tick()).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void tickAtExactlyTheRoundDeadlineMovesToRevealAndReturnsTrue() {
            Game game = started();
            game.advanceToDeadline();
            assertThat(game.room().tick()).isTrue();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().roundEndsAt()).isEmpty();
        }

        @Test
        void tickAfterTheRoundAlreadyEndedReturnsFalse() {
            Game game = started();
            game.advanceToDeadline();
            game.room().tick();
            assertThat(game.room().tick()).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void tickIsANoOpInTheLobby() {
            Game game = lobby("Alice");
            game.advanceMillis(1_000_000);
            assertThat(game.room().tick()).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.LOBBY);
        }

        @Test
        void tickIsANoOpInLeaderboardAndFinished() {
            Game game = started(TestQuizzes.of(2), "Alice", "Bob");
            game.nextOk(); // reveal
            game.nextOk(); // leaderboard
            game.advanceMillis(1_000_000);
            assertThat(game.room().tick()).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.LEADERBOARD);
            game.nextOk(); // question 1
            game.nextOk(); // reveal
            game.nextOk(); // finished
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            assertThat(game.room().tick()).isFalse();
        }

        @Test
        void lateTimeoutAnswersGivenBeforeTheTickAreScoredOthersGetZero() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            game.advanceToDeadline();
            assertThat(game.room().tick()).isTrue();
            assertThat(game.player(0).view().score()).isEqualTo(1000);
            assertThat(game.player(1).view().score()).isZero();
        }

        @Test
        void usesTheTimeLimitOfTheCurrentQuestionForEndsAt() {
            Game game = started();
            game.nextQuestion();
            game.nextOk(); // question 1 is 20 s
            Instant startedAt = game.clock().instant();
            assertThat(game.room().roundEndsAt()).contains(startedAt.plusSeconds(20));
            Duration toDeadline = Duration.ofSeconds(20).plus(GRACE).plus(MAX_COMP);
            game.advance(toDeadline.minusMillis(1));
            assertThat(game.room().tick()).isFalse();
            game.advanceMillis(1);
            assertThat(game.room().tick()).isTrue();
        }
    }

    @Nested
    class HostNextTransitions {

        @Test
        void rejectsNextInTheLobbyWithInvalidState() {
            Game game = lobby("Alice");
            assertThat(game.next()).isEqualTo(err(ErrorCode.INVALID_STATE));
        }

        @Test
        void endsTheRoundEarlyQuestionToReveal() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().roundEndsAt()).isEmpty();
        }

        @Test
        void walksRevealLeaderboardQuestionForNonFinalQuestions() {
            Game game = started();
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.LEADERBOARD);
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.room().hostView().questionIndex()).isEqualTo(1);
        }

        @Test
        void startsTheNextQuestionWithFreshStartedAtEndsAtFromTheClock() {
            Game game = started();
            game.nextOk();
            game.nextOk();
            game.advanceMillis(30_000);
            game.nextOk();
            HostQuestion question = game.room().hostView().question();
            assertThat(question.startedAt()).isEqualTo(START_MS + 30_000);
            assertThat(question.endsAt()).isEqualTo(START_MS + 30_000 + 20_000);
            assertThat(question.text()).isEqualTo("Q1?");
        }

        @Test
        void goesFromRevealOfTheLastQuestionStraightToFinished() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
        }

        @Test
        void playsThroughAllQuestionsOfTheSampleQuiz() {
            Game game = started();
            List<Phase> phases = new java.util.ArrayList<>(List.of(game.room().phase()));
            for (int i = 0; i < 8 && game.room().phase() != Phase.FINISHED; i++) {
                game.nextOk();
                phases.add(game.room().phase());
            }
            assertThat(phases)
                    .containsExactly(
                            Phase.QUESTION, Phase.REVEAL, Phase.LEADERBOARD,
                            Phase.QUESTION, Phase.REVEAL, Phase.LEADERBOARD,
                            Phase.QUESTION, Phase.REVEAL, Phase.FINISHED);
        }

        @Test
        void aNextThatRacedTheAutoRevealIsRejectedAndTheRevealScreenStays() {
            Game game = started();
            // the host clicks "end round" while looking at question 0 ...
            game.answerOk(0, 0, Q0_CORRECT);
            game.answerOk(1, 0, 0); // ... but the last answer closed the round first (FR-11)
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            long version = game.room().version();

            assertThat(game.room().next(Phase.QUESTION, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));

            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().version()).isEqualTo(version);
            assertThat(game.room().hostView().reveal()).isNotNull();
        }

        @Test
        void aNextForAnotherQuestionIsRejected() {
            Game game = started();
            game.nextOk(); // reveal
            game.nextQuestion(); // leaderboard, question 1 is running
            assertThat(game.room().next(Phase.QUESTION, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
            assertThat(game.room().next(Phase.LEADERBOARD, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.room().questionIndex()).isEqualTo(1);
            ok(game.room().next(Phase.QUESTION, 1));
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void aNextAfterTheDeadlineClosedTheRoundIsRejected() {
            Game game = started();
            game.advanceToDeadline();
            assertThat(game.room().tick()).isTrue();
            assertThat(game.room().next(Phase.QUESTION, 0)).isEqualTo(err(ErrorCode.INVALID_STATE));
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void rejectsNextInFinishedWithInvalidState() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.nextOk();
            game.nextOk();
            assertThat(game.next()).isEqualTo(err(ErrorCode.INVALID_STATE));
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
        }
    }

    @Nested
    class FR12Reveal {

        @Test
        void hostRevealHasTheCorrectIndexAndPerChoiceCounts() {
            Game game = started("Alice", "Bob", "Carol");
            game.answerOk(0, 0, 1);
            game.answerOk(1, 0, 1);
            game.answerOk(2, 0, 3);
            HostView view = game.room().hostView();
            assertThat(view.phase()).isEqualTo(Phase.REVEAL);
            assertThat(view.reveal()).isEqualTo(new RevealInfo(1, List.of(0, 2, 0, 1)));
            assertThat(view.question().text()).isEqualTo("Q0?");
            assertThat(view.answeredCount()).isEqualTo(3);
        }

        @Test
        void countsArrayHasOneSlotPerChoiceEvenIfNobodyAnswered() {
            Game game = started();
            game.nextOk();
            assertThat(game.room().hostView().reveal()).isEqualTo(new RevealInfo(1, List.of(0, 0, 0, 0)));
        }

        @Test
        void revealIsNullOutsideTheRevealPhase() {
            Game game = started();
            assertThat(game.room().hostView().reveal()).isNull();
            game.nextOk(); // reveal
            game.nextOk(); // leaderboard
            assertThat(game.room().hostView().phase()).isEqualTo(Phase.LEADERBOARD);
            assertThat(game.room().hostView().reveal()).isNull();
        }

        @Test
        void playerSeesWhetherTheyWereRightAndTheCorrectIndexAfterTheRound() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            game.answerOk(1, 0, Q0_WRONG);
            assertThat(game.player(0).view().lastResult()).isEqualTo(new AnswerResult(true, 1000, 1, 1, 0L));
            assertThat(game.player(1).view().lastResult()).isEqualTo(new AnswerResult(false, 0, 0, 1, 0L));
        }

        @Test
        void playerKeepsTheQuestionAndMyAnswerInReveal() {
            Game game = started();
            game.answerOk(0, 0, 2);
            game.nextOk();
            PlayerView view = game.player(0).view();
            assertThat(view.phase()).isEqualTo(Phase.REVEAL);
            assertThat(view.question().text()).isEqualTo("Q0?");
            assertThat(view.myAnswer()).isEqualTo(2);
        }
    }

    @Nested
    class FR13ScoringInsideTheRoom {

        @Test
        void awardsPointsOnlyWhenTheRoundEndsNotOnAnswer() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.player(0).view().score()).isZero();
            assertThat(game.room().hostView().players().get(0).score()).isZero();
            game.nextOk();
            assertThat(game.player(0).view().score()).isEqualTo(1000);
        }

        @Test
        void scoresByResponseTimeMeasuredWithTheClock() {
            Game game = started("Alice", "Bob", "Carol");
            game.answerOk(0, 0, Q0_CORRECT);
            game.advanceMillis(5_000);
            game.answerOk(1, 0, Q0_CORRECT);
            game.advanceMillis(5_000);
            game.answerOk(2, 0, Q0_CORRECT);
            assertThat(game.player(0).view().score()).isEqualTo(1000);
            assertThat(game.player(1).view().score()).isEqualTo(750);
            assertThat(game.player(2).view().score()).isEqualTo(500);
        }

        @Test
        void gives0PointsForAWrongAnswer() {
            Game game = started();
            game.answerOk(0, 0, Q0_WRONG);
            game.nextOk();
            assertThat(game.player(0).view().score()).isZero();
        }

        @Test
        void gives0PointsAndStreak0ToAPlayerWhoDidNotAnswer() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            game.advanceToDeadline();
            game.room().tick();
            assertThat(game.player(1).view().lastResult()).isEqualTo(new AnswerResult(false, 0, 0, 1, null));
            assertThat(game.player(1).view().myAnswer()).isNull();
        }

        @Test
        void accumulatesScoreAcrossQuestions() {
            Game game = started("Alice");
            game.answerOk(0, 0, 1); // Q0 correct = 1000
            game.nextQuestion();
            game.answerOk(0, 1, 0); // Q1 correct = 1000 + streak 2 bonus 100
            assertThat(game.player(0).view().score()).isEqualTo(2100);
        }

        @Test
        void growsTheStreakBonusBy100PerCorrectAnswerAndCapsItAtPlus500() {
            Game game = started(TestQuizzes.of(8), "Alice");
            List<Integer> gained = new java.util.ArrayList<>();
            List<Integer> streaks = new java.util.ArrayList<>();
            for (int q = 0; q < 8; q++) {
                game.answerOk(0, q, 0);
                AnswerResult result = game.player(0).view().lastResult();
                gained.add(result.pointsGained());
                streaks.add(result.streak());
                if (q < 7) {
                    game.nextQuestion();
                }
            }
            assertThat(gained).containsExactly(1000, 1100, 1200, 1300, 1400, 1500, 1500, 1500);
            assertThat(streaks).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
            assertThat(game.player(0).view().score()).isEqualTo(1000 + 1100 + 1200 + 1300 + 1400 + 1500 * 3);
        }

        @Test
        void aWrongAnswerResetsTheStreak() {
            Game game = started(TestQuizzes.of(4), "Alice");
            game.answerOk(0, 0, 0); // 1000, streak 1
            game.nextQuestion();
            game.answerOk(0, 1, 0); // 1100, streak 2
            game.nextQuestion();
            game.answerOk(0, 2, 3); // wrong
            assertThat(game.player(0).view().lastResult().streak()).isZero();
            game.nextQuestion();
            game.answerOk(0, 3, 0);
            AnswerResult result = game.player(0).view().lastResult();
            assertThat(result.pointsGained()).isEqualTo(1000);
            assertThat(result.streak()).isEqualTo(1);
        }

        @Test
        void notAnsweringResetsTheStreak() {
            Game game = started(TestQuizzes.of(3), "Alice", "Bob");
            game.answerOk(0, 0, 0);
            game.answerOk(1, 0, 0);
            game.nextQuestion();
            game.answerOk(0, 1, 0); // Alice streak 2
            game.advanceToDeadline();
            game.room().tick(); // Bob skipped Q1
            assertThat(game.player(1).view().lastResult().streak()).isZero();
            game.nextQuestion();
            game.answerOk(0, 2, 0);
            game.answerOk(1, 2, 0);
            AnswerResult alice = game.player(0).view().lastResult();
            AnswerResult bob = game.player(1).view().lastResult();
            assertThat(alice.pointsGained()).isEqualTo(1200);
            assertThat(alice.streak()).isEqualTo(3);
            assertThat(bob.pointsGained()).isEqualTo(1000);
            assertThat(bob.streak()).isEqualTo(1);
        }

        @Test
        void keepsStreaksIndependentPerPlayer() {
            Game game = started(TestQuizzes.of(2), "Alice", "Bob");
            game.answerOk(0, 0, 0);
            game.answerOk(1, 0, 3);
            game.nextQuestion();
            game.answerOk(0, 1, 0);
            game.answerOk(1, 1, 0);
            assertThat(game.player(0).view().lastResult().streak()).isEqualTo(2);
            assertThat(game.player(1).view().lastResult().streak()).isEqualTo(1);
        }
    }

    @Nested
    class FR14Leaderboard {

        /** Q0 correct = 1. Alice/Bob 1000 (tie), Carol 750, Dave wrong -> 0. Join order: Bob, Alice, Carol, Dave. */
        private Game playedRound() {
            Game game = started("Bob", "Alice", "Carol", "Dave");
            game.answerOk(0, 0, Q0_CORRECT);
            game.answerOk(1, 0, Q0_CORRECT);
            game.advanceMillis(5_000);
            game.answerOk(2, 0, Q0_CORRECT);
            game.answerOk(3, 0, Q0_WRONG);
            return game;
        }

        @Test
        void sortsByScoreDescThenNicknameAscWithCompetitionRanking1134() {
            Game game = playedRound();
            assertThat(game.room().hostView().leaderboard())
                    .extracting(LeaderboardEntry::nickname, LeaderboardEntry::score, LeaderboardEntry::rank)
                    .containsExactly(
                            org.assertj.core.api.Assertions.tuple("Alice", 1000, 1),
                            org.assertj.core.api.Assertions.tuple("Bob", 1000, 1),
                            org.assertj.core.api.Assertions.tuple("Carol", 750, 3),
                            org.assertj.core.api.Assertions.tuple("Dave", 0, 4));
        }

        @Test
        void entriesCarryPlayerIds() {
            Game game = playedRound();
            assertThat(game.room().hostView().leaderboard().get(0).playerId()).isEqualTo(game.id(1));
        }

        @Test
        void skipsRanksAfterATieOfThree1114() {
            Game game = started("C", "B", "A", "D");
            game.answerOk(0, 0, Q0_CORRECT);
            game.answerOk(1, 0, Q0_CORRECT);
            game.answerOk(2, 0, Q0_CORRECT);
            game.answerOk(3, 0, Q0_WRONG);
            assertThat(nickRank(game.room().hostView())).containsExactly("A:1", "B:1", "C:1", "D:4");
        }

        @Test
        void ranksEveryoneOneWhenAllScoresAreZero() {
            Game game = started("Zed", "Amy");
            game.nextOk();
            assertThat(nickRank(game.room().hostView())).containsExactly("Amy:1", "Zed:1");
        }

        @Test
        void aTieInTheMiddle1224() {
            Game game = started("A", "B", "C", "D");
            game.answerOk(0, 0, Q0_CORRECT); // 1000
            game.advanceMillis(5_000);
            game.answerOk(1, 0, Q0_CORRECT); // 750
            game.answerOk(2, 0, Q0_CORRECT); // 750
            game.answerOk(3, 0, Q0_WRONG); // 0
            assertThat(game.room().hostView().leaderboard()).extracting(LeaderboardEntry::rank).containsExactly(1, 2, 2, 4);
        }

        @Test
        void tieBreakUsesCodePointOrderSoUppercaseSortsBeforeLowercase() {
            Game game = started("amy", "Zed");
            game.nextOk();
            // 'Z' (U+005A) < 'a' (U+0061); a case-insensitive or locale collator would put "amy" first
            assertThat(nickRank(game.room().hostView())).containsExactly("Zed:1", "amy:1");
        }

        @Test
        void tieBreakComparesCodePointsNotUtf16UnitsForSupplementaryCharacters() {
            // "a" because a nickname needs a letter (R11); U+FA0E is a CJK letter that NFKC leaves alone
            String bmp = "a\uFA0E"; // U+FA0E: one UTF-16 unit 0xFA0E
            String emoji = "a" + new String(Character.toChars(0x1F600)); // surrogate pair 0xD83D 0xDE00
            // UTF-16 order would put the emoji first (0xD83D < 0xFA0E); code point order puts U+FA0E first.
            Game game = started(emoji, bmp);
            game.nextOk();
            assertThat(game.room().hostView().leaderboard()).extracting(LeaderboardEntry::nickname).containsExactly(bmp, emoji);
        }

        @Test
        void playersSeeTheirOwnRankAndTheTotalPlayerCount() {
            Game game = playedRound();
            assertThat(game.player(1).view().rank()).isEqualTo(1); // Alice
            assertThat(game.player(0).view().rank()).isEqualTo(1); // Bob
            assertThat(game.player(2).view().rank()).isEqualTo(3); // Carol
            assertThat(game.player(3).view().rank()).isEqualTo(4); // Dave
            assertThat(game.player(3).view().totalPlayers()).isEqualTo(4);
        }

        @Test
        void hostPlayersListCarriesScores() {
            Game game = playedRound();
            Map<String, Integer> scores = game.room().hostView().players().stream()
                    .collect(Collectors.toMap(PlayerSummary::nickname, PlayerSummary::score));
            assertThat(scores).containsExactlyInAnyOrderEntriesOf(Map.of("Alice", 1000, "Bob", 1000, "Carol", 750, "Dave", 0));
        }

        @Test
        void rankingReordersAsCumulativeScoresChange() {
            Game game = started(TestQuizzes.of(2), "Alice", "Bob");
            game.answerOk(0, 0, 0); // Alice 1000
            game.answerOk(1, 0, 3); // Bob 0
            assertThat(game.room().hostView().leaderboard().get(0).nickname()).isEqualTo("Alice");
            game.nextQuestion();
            game.answerOk(1, 1, 0); // Bob 1000
            game.nextOk(); // end round: Alice skipped -> 0 gained
            assertThat(game.room().hostView().leaderboard())
                    .extracting(LeaderboardEntry::nickname, LeaderboardEntry::score, LeaderboardEntry::rank)
                    .containsExactly(
                            org.assertj.core.api.Assertions.tuple("Alice", 1000, 1),
                            org.assertj.core.api.Assertions.tuple("Bob", 1000, 1));
        }
    }

    @Nested
    class FR15Finished {

        @Test
        void showsTheFullLeaderboardToTheHostAndFinalRanksToPlayers() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob", "Carol");
            game.answerOk(0, 0, 0);
            game.answerOk(1, 0, 3);
            game.answerOk(2, 0, 3);
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            HostView host = game.room().hostView();
            assertThat(host.phase()).isEqualTo(Phase.FINISHED);
            assertThat(nickRank(host)).containsExactly("Alice:1", "Bob:2", "Carol:2");
            assertThat(game.player(0).view().rank()).isEqualTo(1);
            assertThat(game.player(0).view().score()).isEqualTo(1000);
            assertThat(game.player(2).view().rank()).isEqualTo(2);
        }

        @Test
        void hasNoRunningRound() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.nextOk();
            game.nextOk();
            assertThat(game.room().roundEndsAt()).isEmpty();
            assertThat(game.room().roundDeadline()).isEmpty();
        }
    }

    @Nested
    class LastResultLifecycle {

        @Test
        void isNullInTheLobby() {
            Game game = lobby("Alice");
            assertThat(game.player(0).view().lastResult()).isNull();
        }

        @Test
        void isNullDuringTheFirstQuestion() {
            Game game = started();
            assertThat(game.player(0).view().lastResult()).isNull();
        }

        @Test
        void staysNullWhilePlayerHasAnsweredButTheRoundIsRunning() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            assertThat(game.player(0).view().lastResult()).isNull();
        }

        @Test
        void isPresentInRevealAndStaysInLeaderboard() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            game.nextOk();
            AnswerResult inReveal = game.player(0).view().lastResult();
            assertThat(inReveal).isEqualTo(new AnswerResult(true, 1000, 1, 1, 0L));
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.LEADERBOARD);
            assertThat(game.player(0).view().lastResult()).isEqualTo(inReveal);
        }

        @Test
        void goesBackToNullWhenTheNextQuestionStarts() {
            Game game = started("Alice");
            game.answerOk(0, 0, Q0_CORRECT);
            game.nextQuestion();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.player(0).view().lastResult()).isNull();
        }

        @Test
        void isPresentInFinishedForTheLastRound() {
            Game game = started(TestQuizzes.of(2), "Alice");
            game.answerOk(0, 0, 0);
            game.nextQuestion();
            game.answerOk(0, 1, 3); // wrong on the last question
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            assertThat(game.player(0).view().lastResult()).isEqualTo(new AnswerResult(false, 0, 0, 0, 0L));
        }
    }

    @Nested
    class FR16Reconnect {

        @Test
        void playersAreConnectedByDefault() {
            Game game = lobby("Alice");
            assertThat(game.room().hostView().players().get(0).connected()).isTrue();
        }

        @Test
        void setConnectedIsReflectedInTheHostView() {
            Game game = lobby("Alice", "Bob");
            game.room().setConnected(game.id(0), false);
            Map<String, Boolean> connected = game.room().hostView().players().stream()
                    .collect(Collectors.toMap(PlayerSummary::nickname, PlayerSummary::connected));
            assertThat(connected).containsExactlyInAnyOrderEntriesOf(Map.of("Alice", false, "Bob", true));
            game.room().setConnected(game.id(0), true);
            assertThat(game.room().hostView().players().get(0).connected()).isTrue();
        }

        @Test
        void setConnectedOnAnUnknownPlayerDoesNotThrowOrAddAnyoneAndReturnsFalse() {
            Game game = lobby("Alice");
            assertThat(game.room().setConnected("nobody", false)).isFalse();
            assertThat(game.room().hostView().players()).hasSize(1);
        }

        @Test
        void setConnectedReturnsFalseWhenItDidNotCauseAnAutoReveal() {
            Game game = started("Alice", "Bob", "Carol");
            assertThat(game.room().setConnected(game.id(2), false)).isFalse();
            assertThat(game.room().setConnected(game.id(2), true)).isFalse();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        }

        @Test
        void disconnectingTheLastUnansweredPlayerCausesTheAutoRevealAndReturnsTrue() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.room().setConnected(game.id(1), false)).isTrue();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.player(0).view().score()).isEqualTo(1000);
        }

        @Test
        void aPlayerKeepsScoreRankAndAnswerAcrossADisconnect() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            game.room().setConnected(game.id(0), false);
            game.room().setConnected(game.id(0), true);
            assertThat(game.player(0).view().myAnswer()).isEqualTo(Q0_CORRECT);
            game.nextOk();
            game.room().setConnected(game.id(0), false);
            game.room().setConnected(game.id(0), true);
            assertThat(game.player(0).view().score()).isEqualTo(1000);
            assertThat(game.player(0).view().rank()).isEqualTo(1);
        }

        @Test
        void aDisconnectedPlayerCanStillBeViewedAndStillAnswer() {
            Game game = started();
            game.room().setConnected(game.id(0), false);
            assertThat(game.room().hasPlayer(game.id(0))).isTrue();
            assertThat(game.player(0).view()).isNotNull();
            assertThat(game.answer(0, 0, Q0_CORRECT).isOk()).isTrue();
        }

        @Test
        void aDisconnectedPlayerWhoAnsweredIsStillCountedInAnsweredCountAndRevealCounts() {
            Game game = started("Alice", "Bob", "Carol");
            game.answerOk(0, 0, 1);
            game.room().setConnected(game.id(0), false);
            assertThat(game.room().hostView().answeredCount()).isEqualTo(1);
            game.room().setConnected(game.id(2), false);
            game.answerOk(1, 0, 1);
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().hostView().reveal().counts()).containsExactly(0, 2, 0, 0);
        }
    }

    @Nested
    class NFR1TheCorrectAnswerNeverReachesAPlayerBeforeReveal {

        @Test
        void playerViewHasNoCorrectIndexDuringQuestion() {
            Game game = started();
            for (int i = 0; i < 2; i++) {
                assertThat(game.player(i).view().toString()).doesNotContain("correctIndex");
                assertThat(game.player(i).view().lastResult()).isNull();
            }
        }

        @Test
        void playerViewHasNoCorrectIndexInTheLobby() {
            Game game = lobby("Alice");
            assertThat(game.player(0).view().toString()).doesNotContain("correctIndex");
        }

        @Test
        void playerViewHasNoCorrectIndexAfterThePlayerAnsweredButBeforeTheRoundEnds() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.player(0).view().toString()).doesNotContain("correctIndex");
        }

        @Test
        void playerViewHasNoCorrectIndexDuringTheSecondQuestionAfterAFirstReveal() {
            Game game = started();
            game.nextOk();
            assertThat(game.player(0).view().toString()).contains("correctIndex");
            game.nextOk();
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
            assertThat(game.player(0).view().toString()).doesNotContain("correctIndex");
            assertThat(game.player(0).view().lastResult()).isNull();
        }

        @Test
        void hostViewDuringQuestionExposesNoCorrectIndexBecauseTheProjectorIsVisibleToPlayers() {
            Game game = started();
            assertThat(game.room().hostView().toString()).doesNotContain("correctIndex");
            assertThat(game.room().hostView().reveal()).isNull();
        }

        @Test
        void playerViewExposesCorrectIndexOnlyViaLastResultAfterTheRound() {
            Game game = started();
            game.nextOk();
            PlayerView view = game.player(0).view();
            assertThat(view.lastResult().correctIndex()).isEqualTo(1);
            assertThat(view.question().toString()).doesNotContain("correctIndex");
        }
    }

    @Nested
    class NFR2ServerTimeAndSnapshotViews {

        @Test
        void serverNowEqualsTheClockInBothViewsAndFollowsIt() {
            Game game = started();
            assertThat(game.room().hostView().serverNow()).isEqualTo(START_MS);
            assertThat(game.player(0).view().serverNow()).isEqualTo(START_MS);
            game.advanceMillis(1234);
            assertThat(game.room().hostView().serverNow()).isEqualTo(START_MS + 1234);
            assertThat(game.player(0).view().serverNow()).isEqualTo(START_MS + 1234);
        }

        @Test
        void viewsAreSnapshotsMutatingAReturnedViewDoesNotAffectTheRoom() {
            Game game = started();
            HostView view = game.room().hostView();
            try {
                view.players().clear();
            } catch (UnsupportedOperationException expected) {
                // immutable lists are fine too
            }
            try {
                view.leaderboard().clear();
            } catch (UnsupportedOperationException expected) {
                // immutable lists are fine too
            }
            assertThat(game.room().hostView().players()).hasSize(2);
            assertThat(game.room().hostView().leaderboard()).hasSize(2);
        }
    }

    @Nested
    class NFR10LatencyCompensationInsideTheRoom {

        @Test
        void effectiveElapsedIsWallClockMinusCompensation() {
            Game game = started();
            game.advanceMillis(5_000);
            game.answerOk(0, 0, Q0_CORRECT, Duration.ofMillis(200));
            game.nextOk();
            AnswerResult result = game.player(0).view().lastResult();
            assertThat(result.responseTimeMs()).isEqualTo(4_800L);
            // 1000 * (1 - 0.48 / 2) = 760
            assertThat(result.pointsGained()).isEqualTo(760);
        }

        @Test
        void compensationLargerThanElapsedClampsToZero() {
            Game game = started();
            game.advanceMillis(100);
            game.answerOk(0, 0, Q0_CORRECT, Duration.ofMillis(400));
            game.nextOk();
            AnswerResult result = game.player(0).view().lastResult();
            assertThat(result.responseTimeMs()).isZero();
            assertThat(result.pointsGained()).isEqualTo(1000);
        }

        @Test
        void aSlowPlayerWithCompensationScoresLikeAFastOneWithNone() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT); // fast network, instant
            game.advanceMillis(300);
            game.answerOk(1, 0, Q0_CORRECT, Duration.ofMillis(300)); // 300 ms behind the network
            assertThat(game.player(0).view().score()).isEqualTo(game.player(1).view().score());
        }

        @Test
        void responseTimeIsTheEffectiveElapsedClampedToTheTimeLimit() {
            Game game = started();
            game.advanceMillis(Q0_LIMIT_MS + 100); // late, but inside the grace window
            game.answerOk(0, 0, Q0_CORRECT);
            game.nextOk();
            assertThat(game.player(0).view().lastResult().responseTimeMs()).isEqualTo(Q0_LIMIT_MS);
        }

        @Test
        void compensationMovesTheTooLateBoundary() {
            Game game = started();
            game.advance(Q0_LIMIT.plus(GRACE).plusMillis(100));
            assertThat(game.answer(0, 0, Q0_CORRECT)).isEqualTo(err(ErrorCode.TOO_LATE));
            assertThat(game.answer(0, 0, Q0_CORRECT, Duration.ofMillis(99))).isEqualTo(err(ErrorCode.TOO_LATE));
            assertThat(game.answer(0, 0, Q0_CORRECT, Duration.ofMillis(100)).isOk()).isTrue();
        }

        @Test
        void maxCompensationKeepsAnAnswerAcceptedUntilTheRoundDeadline() {
            Game game = started();
            game.advanceToDeadline();
            // now == roundDeadline: now - MAX == endsAt + GRACE, so still accepted (tick has not run yet)
            assertThat(game.answer(0, 0, Q0_CORRECT, MAX_COMP).isOk()).isTrue();
            assertThat(game.answer(1, 0, Q0_CORRECT)).isEqualTo(err(ErrorCode.TOO_LATE));
        }

        @Test
        void inflatedRttGivesNoAdvantageBeyondMax() {
            Game honest = started();
            Game cheater = started();
            honest.advanceMillis(5_000);
            cheater.advanceMillis(5_000);
            Duration honestComp = LatencyCompensation.compensation(Duration.ZERO, Duration.ofMillis(500));
            Duration cheatComp = LatencyCompensation.compensation(Duration.ZERO, Duration.ofHours(1));
            honest.answerOk(0, 0, Q0_CORRECT, honestComp);
            cheater.answerOk(0, 0, Q0_CORRECT, cheatComp);
            honest.nextOk();
            cheater.nextOk();
            AnswerResult a = honest.player(0).view().lastResult();
            AnswerResult b = cheater.player(0).view().lastResult();
            assertThat(b.responseTimeMs()).isEqualTo(a.responseTimeMs()).isEqualTo(4_500L);
            assertThat(b.pointsGained()).isEqualTo(a.pointsGained());
        }

        @Test
        void compensationDoesNotAffectNonCorrectAnswersScoring() {
            Game game = started();
            game.advanceMillis(1_000);
            game.answerOk(0, 0, Q0_WRONG, MAX_COMP);
            game.nextOk();
            AnswerResult result = game.player(0).view().lastResult();
            assertThat(result.correct()).isFalse();
            assertThat(result.pointsGained()).isZero();
            // effective elapsed = 1000 ms - 500 ms compensation
            assertThat(result.responseTimeMs()).isEqualTo(500L);
        }
    }

    @Nested
    class StateVersion {

        @Test
        void incrementsOnEverySuccessfulStateChange() {
            Game game = lobby();
            long v0 = game.room().version();
            String alice = ok(game.room().join("Alice"));
            long v1 = game.room().version();
            assertThat(v1).isGreaterThan(v0);
            ok(game.room().join("Bob"));
            long v2 = game.room().version();
            assertThat(v2).isGreaterThan(v1);
            ok(game.room().kick(alice));
            long v3 = game.room().version();
            assertThat(v3).isGreaterThan(v2);
            ok(game.room().start());
            long v4 = game.room().version();
            assertThat(v4).isGreaterThan(v3);
            ok(game.room().answer(game.room().hostView().players().get(0).id(), 0, 0, Duration.ZERO));
            long v5 = game.room().version();
            assertThat(v5).isGreaterThan(v4);
            ok(game.next());
            assertThat(game.room().version()).isGreaterThan(v5);
        }

        @Test
        void doesNotChangeOnRejectedCommands() {
            Game game = started();
            long before = game.room().version();
            game.room().join("Late");
            game.room().kick(game.id(0));
            game.room().start();
            game.answer(0, 5, 0);
            game.answer(0, 0, 99);
            game.room().answer("nobody", 0, 0, Duration.ZERO);
            assertThat(game.room().version()).isEqualTo(before);
        }

        @Test
        void doesNotChangeOnANoOpTickOrOnReads() {
            Game game = started();
            long before = game.room().version();
            assertThat(game.room().tick()).isFalse();
            game.room().hostView();
            game.player(0).view();
            game.room().snapshot();
            assertThat(game.room().version()).isEqualTo(before);
        }

        @Test
        void incrementsWhenATickClosesTheRound() {
            Game game = started();
            long before = game.room().version();
            game.advanceToDeadline();
            assertThat(game.room().tick()).isTrue();
            assertThat(game.room().version()).isGreaterThan(before);
        }

        @Test
        void incrementsWhenAConnectionChangeAutoRevealsAndWhenItChangesTheFlag() {
            Game game = started("Alice", "Bob", "Carol");
            long before = game.room().version();
            game.room().setConnected(game.id(2), false);
            long afterFlag = game.room().version();
            assertThat(afterFlag).isGreaterThan(before);
            game.answerOk(0, 0, 0);
            long afterAnswer = game.room().version();
            game.room().setConnected(game.id(1), false); // Bob never answered: auto reveal
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().version()).isGreaterThan(afterAnswer);
        }
    }

    @Nested
    class FR18AnalyticsInTheRoom {

        private Game playedGame() {
            // makeQuiz(2): both questions have 4 choices, correct index 0, 10 s.
            Game game = started(TestQuizzes.of(2), "Alice", "Bob", "Carol");
            game.advanceMillis(1_000);
            game.answerOk(0, 0, 0); // Alice correct at 1000 ms
            game.advanceMillis(1_000);
            game.answerOk(2, 0, 1); // Carol wrong at 2000 ms
            game.advanceMillis(1_000);
            game.answerOk(1, 0, 0); // Bob correct at 3000 ms -> auto reveal
            game.nextQuestion();
            game.advanceMillis(500);
            game.answerOk(0, 1, 0); // Alice correct at 500 ms
            game.advanceMillis(1_000);
            game.answerOk(1, 1, 2); // Bob wrong at 1500 ms
            game.advanceToDeadline();
            assertThat(game.room().tick()).isTrue(); // Carol never answered Q1
            game.nextOk();
            return game;
        }

        @Test
        void isAbsentOutsideFinished() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            assertThat(game.room().analytics()).isEmpty();
            assertThat(game.room().hostView().analytics()).isNull();
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
            assertThat(game.room().analytics()).isEmpty();
            assertThat(game.room().hostView().analytics()).isNull();
            game.nextOk();
            assertThat(game.room().analytics()).isPresent();
            assertThat(game.room().hostView().analytics()).isNotNull();
        }

        @Test
        void hostViewAnalyticsEqualsTheRoomAnalytics() {
            Game game = playedGame();
            assertThat(game.room().hostView().analytics()).isEqualTo(game.room().analytics().orElseThrow());
        }

        @Test
        void reflectsWhatPlayersAnsweredWithServerMeasuredTimes() {
            var analytics = playedGame().room().analytics().orElseThrow();
            // totals: Alice 2, Bob 1, Carol 0 -> g = round(0.27 * 3) = 1, upper = Alice, lower = Carol
            // p0 = 2/3 (Alice, Bob), p1 = 1/3 (Alice); D0 = 1 - 0 = 1, D1 = 1 - 0 = 1
            // KR-20 = 2 * (1 - (2/9 + 2/9) / (2/3)) = 2/3; mean correct rate = 3 / (3 * 2) = 0.5
            assertThat(analytics.participants()).isEqualTo(3);
            assertThat(analytics.reliableSample()).isFalse();
            assertThat(analytics.meanCorrectRate()).isCloseTo(0.5, org.assertj.core.api.Assertions.within(1e-9));
            assertThat(analytics.kr20()).isCloseTo(2.0 / 3.0, org.assertj.core.api.Assertions.within(1e-9));
            assertThat(analytics.questions()).hasSize(2);

            var q0 = analytics.questions().get(0);
            assertThat(q0.responses()).isEqualTo(3);
            assertThat(q0.difficulty()).isCloseTo(2.0 / 3.0, org.assertj.core.api.Assertions.within(1e-9));
            assertThat(q0.discrimination()).isCloseTo(1.0, org.assertj.core.api.Assertions.within(1e-9));
            assertThat(q0.choiceCounts()).containsExactly(2, 1, 0, 0);
            assertThat(q0.upperChoiceCounts()).containsExactly(1, 0, 0, 0);
            assertThat(q0.lowerChoiceCounts()).containsExactly(0, 1, 0, 0);
            // correct at 1000 ms (Alice) and 3000 ms (Bob)
            assertThat(q0.meanCorrectTimeMs()).isCloseTo(2000.0, org.assertj.core.api.Assertions.within(1e-9));

            var q1 = analytics.questions().get(1);
            assertThat(q1.responses()).isEqualTo(2);
            assertThat(q1.difficulty()).isCloseTo(1.0 / 3.0, org.assertj.core.api.Assertions.within(1e-9));
            assertThat(q1.choiceCounts()).containsExactly(1, 0, 1, 0);
            assertThat(q1.meanCorrectTimeMs()).isCloseTo(500.0, org.assertj.core.api.Assertions.within(1e-9));
        }

        @Test
        void usesCompensatedEffectiveTimesForMeanCorrectTime() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.advanceMillis(2_000);
            game.answerOk(0, 0, 0, Duration.ofMillis(300)); // effective 1700 ms
            game.advanceMillis(2_000);
            game.answerOk(1, 0, 0, Duration.ZERO); // effective 4000 ms
            game.nextOk();
            var q0 = game.room().analytics().orElseThrow().questions().get(0);
            assertThat(q0.meanCorrectTimeMs()).isCloseTo(2850.0, org.assertj.core.api.Assertions.within(1e-9));
        }

        @Test
        void countsOnlyFinalPlayersKickedLobbyPlayersAreNotParticipants() {
            Game game = lobby("Alice", "Bob", "Mallory");
            ok(game.room().kick(game.id(2)));
            ok(game.room().start());
            game.answerOk(0, 0, Q0_CORRECT);
            game.answerOk(1, 0, Q0_WRONG); // both answered -> auto reveal (FR-11)
            game.nextOk(); // leaderboard
            game.nextOk(); // Q1
            game.nextOk(); // reveal
            game.nextOk(); // leaderboard
            game.nextOk(); // Q2
            game.nextOk(); // reveal
            game.nextOk(); // finished
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            assertThat(game.room().analytics().orElseThrow().participants()).isEqualTo(2);
        }
    }

    @Test
    void phaseEnumHasTheFiveGamePhases() {
        assertThat(Phase.values())
                .containsExactly(Phase.LOBBY, Phase.QUESTION, Phase.REVEAL, Phase.LEADERBOARD, Phase.FINISHED);
    }

    /** Review R6: the connection epoch orders a rejoin and the late close of the old socket. */
    @Nested
    class FR16ConnectionEpoch {

        @Test
        void aJoinedPlayerStartsAtEpochOneAndEveryReconnectIncrementsIt() {
            Game game = lobby("Alice");
            assertThat(game.room().epochOf(game.id(0))).hasValue(1);
            assertThat(game.room().reconnect(game.id(0))).hasValue(2);
            assertThat(game.room().reconnect(game.id(0))).hasValue(3);
            assertThat(game.room().epochOf("ghost")).isEmpty();
            assertThat(game.room().reconnect("ghost")).isEmpty();
        }

        @Test
        void aDisconnectFromAnOlderEpochIsIgnored() {
            Game game = started();
            long old = game.room().epochOf(game.id(1)).orElseThrow();
            game.room().reconnect(game.id(1));
            long version = game.room().version();

            assertThat(game.room().setConnected(game.id(1), false, old)).isFalse();

            assertThat(game.room().hostView().players().get(1).connected()).isTrue();
            assertThat(game.room().version()).isEqualTo(version);
        }

        @Test
        void aDisconnectFromTheCurrentEpochCounts() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            long current = game.room().reconnect(game.id(1)).orElseThrow();
            assertThat(game.room().setConnected(game.id(1), false, current)).isTrue(); // closes the round (FR-11)
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void theEpochSurvivesASnapshot() {
            Game game = lobby("Alice");
            game.room().reconnect(game.id(0));
            GameRoom restored = GameRoom.restore(game.room().snapshot(), game.clock(), TestGames.sequentialIds());
            assertThat(restored.epochOf(game.id(0))).hasValue(2);
        }
    }
}
