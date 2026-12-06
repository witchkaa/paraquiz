import { LIMITS, SCORING } from '@paraquiz/shared'
import { describe, expect, it } from 'vitest'
import {
  createGame,
  expectOk,
  makeQuiz,
  nextQuestion,
  START_TIME,
  sampleQuiz,
  startedGame,
} from './helpers.ts'

const Q0_LIMIT_MS = 10_000
const Q0_CORRECT = 1
const Q0_WRONG = 0

describe('FR-5 room creation', () => {
  it('exposes the pin and starts in the lobby', () => {
    const { room } = createGame({ pin: '654321' })
    expect(room.pin).toBe('654321')
    expect(room.phase).toBe('lobby')
    expect(room.roundEndsAt).toBeNull()
  })

  it('host view in the lobby has pin, title, no question and questionIndex -1', () => {
    const { room, clock } = createGame({ pin: '654321', players: ['Alice'] })
    const view = room.toHostView()
    expect(view.role).toBe('host')
    expect(view.pin).toBe('654321')
    expect(view.phase).toBe('lobby')
    expect(view.quizTitle).toBe(sampleQuiz.title)
    expect(view.totalQuestions).toBe(sampleQuiz.questions.length)
    expect(view.questionIndex).toBe(-1)
    expect(view.question).toBeNull()
    expect(view.reveal).toBeNull()
    expect(view.answeredCount).toBe(0)
    expect(view.serverNow).toBe(clock.now())
  })
})

describe('FR-6 join', () => {
  it('returns the generated player id and shows the player in the host lobby', () => {
    const { room } = createGame()
    const { playerId } = expectOk(room.join('Alice'))
    expect(playerId).toBe('id-1')
    expect(room.hasPlayer(playerId)).toBe(true)
    expect(room.toHostView().players).toEqual([
      { id: 'id-1', nickname: 'Alice', score: 0, connected: true },
    ])
  })

  it('trims the nickname', () => {
    const { room } = createGame()
    expectOk(room.join('  Alice  '))
    expect(room.toHostView().players.map((p) => p.nickname)).toEqual(['Alice'])
  })

  it('rejects a duplicate nickname', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.join('Alice')).toEqual({ ok: false, error: 'NICKNAME_TAKEN' })
  })

  it('treats nicknames as case-insensitively unique', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.join('aLICE')).toEqual({ ok: false, error: 'NICKNAME_TAKEN' })
  })

  it('compares nicknames after trimming', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.join('  alice ')).toEqual({ ok: false, error: 'NICKNAME_TAKEN' })
  })

  it('does not add a player when the join is rejected', () => {
    const { room } = createGame({ players: ['Alice'] })
    room.join('alice')
    expect(room.toHostView().players).toHaveLength(1)
    expect(room.hasPlayer('id-2')).toBe(false)
  })

  it('allows different nicknames', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.join('Alicia').ok).toBe(true)
  })

  it('rejects joins once the game has started', () => {
    const { room } = startedGame()
    expect(room.join('Carol')).toEqual({ ok: false, error: 'GAME_ALREADY_STARTED' })
  })

  it('rejects joins with an already-taken nickname after start as GAME_ALREADY_STARTED', () => {
    const { room } = startedGame()
    expect(room.join('Alice')).toEqual({ ok: false, error: 'GAME_ALREADY_STARTED' })
  })

  it('rejects joins in every non-lobby phase', () => {
    const { room } = startedGame({ quiz: makeQuiz(1) })
    expectOk(room.next()) // reveal
    expect(room.join('Late1')).toEqual({ ok: false, error: 'GAME_ALREADY_STARTED' })
    expectOk(room.next()) // finished (last question)
    expect(room.phase).toBe('finished')
    expect(room.join('Late2')).toEqual({ ok: false, error: 'GAME_ALREADY_STARTED' })
  })

  it('enforces a custom maxPlayers', () => {
    const { room } = createGame({ maxPlayers: 2, players: ['A', 'B'] })
    expect(room.join('C')).toEqual({ ok: false, error: 'ROOM_FULL' })
    expect(room.toHostView().players).toHaveLength(2)
  })

  it('defaults maxPlayers to LIMITS.maxPlayersPerRoom', () => {
    const { room } = createGame()
    for (let i = 0; i < LIMITS.maxPlayersPerRoom; i++) {
      expect(room.join(`player-${i}`).ok).toBe(true)
    }
    expect(room.join('one-too-many')).toEqual({ ok: false, error: 'ROOM_FULL' })
  })

  it('frees a slot when a player is kicked', () => {
    const { room, ids } = createGame({ maxPlayers: 1, players: ['A'] })
    expectOk(room.kick(ids[0] ?? ''))
    expect(room.join('B').ok).toBe(true)
  })
})

describe('FR-7 kick', () => {
  it('removes the player from the lobby', () => {
    const { room, ids } = createGame({ players: ['Alice', 'Bob'] })
    const aliceId = ids[0] ?? ''
    expectOk(room.kick(aliceId))
    expect(room.hasPlayer(aliceId)).toBe(false)
    expect(room.toHostView().players.map((p) => p.nickname)).toEqual(['Bob'])
  })

  it('rejects an unknown player with INVALID_PAYLOAD', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.kick('nobody')).toEqual({ ok: false, error: 'INVALID_PAYLOAD' })
  })

  it('rejects kicking the same player twice', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expectOk(room.kick(ids[0] ?? ''))
    expect(room.kick(ids[0] ?? '')).toEqual({ ok: false, error: 'INVALID_PAYLOAD' })
  })

  it('rejects kick after the game has started', () => {
    const { room, ids } = startedGame()
    expect(room.kick(ids[0] ?? '')).toEqual({ ok: false, error: 'INVALID_STATE' })
    expect(room.hasPlayer(ids[0] ?? '')).toBe(true)
  })

  it('frees the nickname of a kicked player', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expectOk(room.kick(ids[0] ?? ''))
    expect(room.join('alice').ok).toBe(true)
  })

  it('makes toPlayerView throw for the kicked player', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expectOk(room.kick(ids[0] ?? ''))
    expect(() => room.toPlayerView(ids[0] ?? '')).toThrow()
  })
})

describe('FR-8 start', () => {
  it('rejects start without players with NO_PLAYERS', () => {
    const { room } = createGame()
    expect(room.start()).toEqual({ ok: false, error: 'NO_PLAYERS' })
    expect(room.phase).toBe('lobby')
  })

  it('rejects start after all players were kicked', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expectOk(room.kick(ids[0] ?? ''))
    expect(room.start()).toEqual({ ok: false, error: 'NO_PLAYERS' })
  })

  it('moves to question 0 with a single player', () => {
    const { room } = createGame({ players: ['Alice'] })
    expectOk(room.start())
    expect(room.phase).toBe('question')
    expect(room.toHostView().questionIndex).toBe(0)
  })

  it('rejects a second start with INVALID_STATE', () => {
    const { room } = startedGame()
    expect(room.start()).toEqual({ ok: false, error: 'INVALID_STATE' })
    expect(room.phase).toBe('question')
  })

  it('sets startedAt from the clock and endsAt from the time limit', () => {
    const { room, clock } = createGame({ players: ['Alice'] })
    clock.advance(5_000)
    expectOk(room.start())
    const question = room.toHostView().question
    expect(question?.startedAt).toBe(START_TIME + 5_000)
    expect(question?.endsAt).toBe(START_TIME + 5_000 + Q0_LIMIT_MS)
    expect(question?.timeLimitSec).toBe(10)
    expect(room.roundEndsAt).toBe(START_TIME + 5_000 + Q0_LIMIT_MS)
  })
})

describe('FR-9 question views', () => {
  it('host sees the question text, choices and timing', () => {
    const { room } = startedGame()
    const view = room.toHostView()
    expect(view.phase).toBe('question')
    expect(view.question).toEqual({
      text: 'Q0?',
      choices: ['a', 'b', 'c', 'd'],
      timeLimitSec: 10,
      startedAt: START_TIME,
      endsAt: START_TIME + Q0_LIMIT_MS,
    })
    expect(view.reveal).toBeNull()
  })

  it('player sees only text, choicesCount and timing', () => {
    const { room, ids } = startedGame()
    const view = room.toPlayerView(ids[0] ?? '')
    expect(view.phase).toBe('question')
    expect(view.question).toEqual({
      text: 'Q0?',
      choicesCount: 4,
      timeLimitSec: 10,
      startedAt: START_TIME,
      endsAt: START_TIME + Q0_LIMIT_MS,
    })
  })

  it('player view carries identity, totals and score', () => {
    const { room, ids } = startedGame()
    const view = room.toPlayerView(ids[1] ?? '')
    expect(view.role).toBe('player')
    expect(view.pin).toBe('123456')
    expect(view.playerId).toBe(ids[1])
    expect(view.nickname).toBe('Bob')
    expect(view.score).toBe(0)
    expect(view.totalPlayers).toBe(2)
    expect(view.questionIndex).toBe(0)
    expect(view.totalQuestions).toBe(3)
    expect(view.quizTitle).toBe(sampleQuiz.title)
  })

  it('player view in the lobby has no question and rank null', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    const view = room.toPlayerView(ids[0] ?? '')
    expect(view.phase).toBe('lobby')
    expect(view.question).toBeNull()
    expect(view.rank).toBeNull()
    expect(view.questionIndex).toBe(-1)
    expect(view.myAnswer).toBeNull()
    expect(view.totalPlayers).toBe(1)
  })

  it('players start the first round tied at rank 1', () => {
    const { room, ids } = startedGame()
    expect(room.toPlayerView(ids[0] ?? '').rank).toBe(1)
    expect(room.toPlayerView(ids[1] ?? '').rank).toBe(1)
  })

  it('toPlayerView throws for an unknown player', () => {
    const { room } = startedGame()
    expect(() => room.toPlayerView('nobody')).toThrow()
  })
})

describe('FR-10 answer validation', () => {
  it('rejects answers in the lobby with INVALID_STATE', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expect(room.answer(ids[0] ?? '', 0, 0)).toEqual({ ok: false, error: 'INVALID_STATE' })
  })

  it('rejects answers during reveal with INVALID_STATE', () => {
    const { room, ids } = startedGame()
    expectOk(room.next())
    expect(room.answer(ids[0] ?? '', 0, 0)).toEqual({ ok: false, error: 'INVALID_STATE' })
  })

  it('rejects answers in the finished phase with INVALID_STATE', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(1) })
    expectOk(room.next())
    expectOk(room.next())
    expect(room.phase).toBe('finished')
    expect(room.answer(ids[0] ?? '', 0, 0)).toEqual({ ok: false, error: 'INVALID_STATE' })
  })

  it('rejects an answer for a future question with WRONG_QUESTION', () => {
    const { room, ids } = startedGame()
    expect(room.answer(ids[0] ?? '', 1, 0)).toEqual({ ok: false, error: 'WRONG_QUESTION' })
  })

  it('rejects an answer for a previous question with WRONG_QUESTION', () => {
    const { room, ids } = startedGame()
    expectOk(room.next())
    nextQuestion(room) // leaderboard -> question 1
    expect(room.toHostView().questionIndex).toBe(1)
    expect(room.answer(ids[0] ?? '', 0, 0)).toEqual({ ok: false, error: 'WRONG_QUESTION' })
  })

  it('rejects a choice index equal to choices.length with INVALID_PAYLOAD', () => {
    const { room, ids } = startedGame()
    expect(room.answer(ids[0] ?? '', 0, 4)).toEqual({ ok: false, error: 'INVALID_PAYLOAD' })
  })

  it('validates the choice index against the CURRENT question (2 choices on Q1)', () => {
    const { room, ids } = startedGame()
    expectOk(room.next())
    nextQuestion(room)
    expect(room.toHostView().questionIndex).toBe(1)
    expect(room.answer(ids[0] ?? '', 1, 2)).toEqual({ ok: false, error: 'INVALID_PAYLOAD' })
    expect(room.answer(ids[0] ?? '', 1, 1).ok).toBe(true)
  })

  it('accepts the highest valid choice index', () => {
    const { room, ids } = startedGame()
    expect(room.answer(ids[0] ?? '', 0, 3).ok).toBe(true)
  })

  it('rejects a second answer with ALREADY_ANSWERED, even with a different choice', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_WRONG))
    expect(room.answer(ids[0] ?? '', 0, Q0_CORRECT)).toEqual({
      ok: false,
      error: 'ALREADY_ANSWERED',
    })
  })

  it('keeps the first answer after a rejected second one', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, 2))
    room.answer(ids[0] ?? '', 0, 3)
    expect(room.toPlayerView(ids[0] ?? '').myAnswer).toBe(2)
  })

  it('records myAnswer and answeredCount', () => {
    const { room, ids } = startedGame()
    expect(room.toPlayerView(ids[0] ?? '').myAnswer).toBeNull()
    expectOk(room.answer(ids[0] ?? '', 0, 2))
    expect(room.toPlayerView(ids[0] ?? '').myAnswer).toBe(2)
    expect(room.toPlayerView(ids[1] ?? '').myAnswer).toBeNull()
    expect(room.toHostView().answeredCount).toBe(1)
  })

  it('does not count rejected answers', () => {
    const { room, ids } = startedGame()
    room.answer(ids[0] ?? '', 0, 9)
    room.answer(ids[0] ?? '', 5, 0)
    expect(room.toHostView().answeredCount).toBe(0)
    expect(room.toPlayerView(ids[0] ?? '').myAnswer).toBeNull()
  })

  it('resets myAnswer and answeredCount for the next question', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expectOk(room.answer(ids[1] ?? '', 0, 0)) // auto reveal
    nextQuestion(room)
    expect(room.toPlayerView(ids[0] ?? '').myAnswer).toBeNull()
    expect(room.toHostView().answeredCount).toBe(0)
  })
})

describe('FR-10 / ADR-0005 late answers use the injected clock', () => {
  it('accepts an answer exactly at endsAt + grace', () => {
    const { room, clock, ids } = startedGame()
    clock.advance(Q0_LIMIT_MS + SCORING.lateAnswerGraceMs)
    expect(room.answer(ids[0] ?? '', 0, Q0_CORRECT).ok).toBe(true)
  })

  it('rejects an answer 1 ms after endsAt + grace with TOO_LATE', () => {
    const { room, clock, ids } = startedGame()
    clock.advance(Q0_LIMIT_MS + SCORING.lateAnswerGraceMs + 1)
    expect(room.answer(ids[0] ?? '', 0, Q0_CORRECT)).toEqual({ ok: false, error: 'TOO_LATE' })
    expect(room.toHostView().answeredCount).toBe(0)
  })

  it('scores a within-grace answer as the minimum 500', () => {
    const { room, clock, ids } = startedGame()
    clock.advance(Q0_LIMIT_MS + 100)
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expectOk(room.next())
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(500)
  })

  it('measures elapsed time from startedAt, not from room creation', () => {
    const { room, clock, ids } = createGame({ players: ['Alice', 'Bob'] })
    clock.advance(60_000)
    expectOk(room.start())
    clock.advance(5_000)
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expectOk(room.next())
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(750)
  })
})

describe('FR-11 round ends on timeout or when everyone answered', () => {
  it('stays in question while someone has not answered', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expect(room.phase).toBe('question')
    expect(room.roundEndsAt).toBe(START_TIME + Q0_LIMIT_MS)
  })

  it('moves to reveal immediately inside answer() when all players answered', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expectOk(room.answer(ids[1] ?? '', 0, 0))
    expect(room.phase).toBe('reveal')
    expect(room.roundEndsAt).toBeNull()
  })

  it('a disconnected player does not block the auto-reveal', () => {
    const { room, ids } = startedGame()
    room.setConnected(ids[1] ?? '', false)
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expect(room.phase).toBe('reveal')
  })

  it('a reconnected player blocks the auto-reveal again', () => {
    const { room, ids } = startedGame()
    room.setConnected(ids[1] ?? '', false)
    room.setConnected(ids[1] ?? '', true)
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expect(room.phase).toBe('question')
  })

  it('waits for connected players only when some are disconnected', () => {
    const { room, ids } = startedGame({ players: ['Alice', 'Bob', 'Carol'] })
    room.setConnected(ids[2] ?? '', false)
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expect(room.phase).toBe('question')
    expectOk(room.answer(ids[1] ?? '', 0, 0))
    expect(room.phase).toBe('reveal')
  })

  it('tick() before endsAt does nothing', () => {
    const { room, clock } = startedGame()
    clock.advance(Q0_LIMIT_MS - 1)
    expect(room.tick()).toBe(false)
    expect(room.phase).toBe('question')
  })

  it('tick() at exactly endsAt moves to reveal and returns true', () => {
    const { room, clock } = startedGame()
    clock.advance(Q0_LIMIT_MS)
    expect(room.tick()).toBe(true)
    expect(room.phase).toBe('reveal')
    expect(room.roundEndsAt).toBeNull()
  })

  it('tick() after the round already ended returns false', () => {
    const { room, clock } = startedGame()
    clock.advance(Q0_LIMIT_MS)
    room.tick()
    expect(room.tick()).toBe(false)
    expect(room.phase).toBe('reveal')
  })

  it('tick() is a no-op in the lobby', () => {
    const { room, clock } = createGame({ players: ['Alice'] })
    clock.advance(1_000_000)
    expect(room.tick()).toBe(false)
    expect(room.phase).toBe('lobby')
  })

  it('tick() is a no-op in leaderboard and finished', () => {
    const { room, clock } = startedGame({ quiz: makeQuiz(2) })
    expectOk(room.next()) // reveal
    expectOk(room.next()) // leaderboard
    clock.advance(1_000_000)
    expect(room.tick()).toBe(false)
    expect(room.phase).toBe('leaderboard')
  })

  it('late timeout: answers given before the tick are scored, others get 0', () => {
    const { room, clock, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    clock.advance(Q0_LIMIT_MS)
    expect(room.tick()).toBe(true)
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(1000)
    expect(room.toPlayerView(ids[1] ?? '').score).toBe(0)
  })

  it('uses the time limit of the current question for endsAt (Q1 is 20 s)', () => {
    const { room, clock } = startedGame()
    expectOk(room.next()) // reveal
    nextQuestion(room) // leaderboard -> question 1
    const startedAt = clock.now()
    expect(room.roundEndsAt).toBe(startedAt + 20_000)
    clock.advance(19_999)
    expect(room.tick()).toBe(false)
    clock.advance(1)
    expect(room.tick()).toBe(true)
  })
})

describe('host:next transitions', () => {
  it('rejects next in the lobby with INVALID_STATE', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.next()).toEqual({ ok: false, error: 'INVALID_STATE' })
  })

  it('ends the round early: question -> reveal', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expectOk(room.next())
    expect(room.phase).toBe('reveal')
    expect(room.roundEndsAt).toBeNull()
  })

  it('walks reveal -> leaderboard -> question for non-final questions', () => {
    const { room } = startedGame()
    expectOk(room.next())
    expect(room.phase).toBe('reveal')
    expectOk(room.next())
    expect(room.phase).toBe('leaderboard')
    expectOk(room.next())
    expect(room.phase).toBe('question')
    expect(room.toHostView().questionIndex).toBe(1)
  })

  it('starts the next question with fresh startedAt/endsAt from the clock', () => {
    const { room, clock } = startedGame()
    expectOk(room.next())
    expectOk(room.next())
    clock.advance(30_000)
    expectOk(room.next())
    const question = room.toHostView().question
    expect(question?.startedAt).toBe(START_TIME + 30_000)
    expect(question?.endsAt).toBe(START_TIME + 30_000 + 20_000)
    expect(question?.text).toBe('Q1?')
  })

  it('goes from reveal of the last question straight to finished', () => {
    const { room } = startedGame({ quiz: makeQuiz(1) })
    expectOk(room.next())
    expect(room.phase).toBe('reveal')
    expectOk(room.next())
    expect(room.phase).toBe('finished')
  })

  it('plays through all questions of the sample quiz', () => {
    const { room } = startedGame()
    const phases = [room.phase]
    for (let i = 0; i < 8; i++) {
      if (room.phase === 'finished') break
      expectOk(room.next())
      phases.push(room.phase)
    }
    expect(phases).toEqual([
      'question',
      'reveal',
      'leaderboard',
      'question',
      'reveal',
      'leaderboard',
      'question',
      'reveal',
      'finished',
    ])
  })

  it('rejects next in finished with INVALID_STATE', () => {
    const { room } = startedGame({ quiz: makeQuiz(1) })
    expectOk(room.next())
    expectOk(room.next())
    expect(room.next()).toEqual({ ok: false, error: 'INVALID_STATE' })
    expect(room.phase).toBe('finished')
  })
})

describe('FR-12 reveal', () => {
  it('host reveal has the correct index and per-choice counts', () => {
    const { room, ids } = startedGame({ players: ['Alice', 'Bob', 'Carol'] })
    expectOk(room.answer(ids[0] ?? '', 0, 1))
    expectOk(room.answer(ids[1] ?? '', 0, 1))
    expectOk(room.answer(ids[2] ?? '', 0, 3))
    const view = room.toHostView()
    expect(view.phase).toBe('reveal')
    expect(view.reveal).toEqual({ correctIndex: 1, counts: [0, 2, 0, 1] })
    expect(view.question?.text).toBe('Q0?')
    expect(view.answeredCount).toBe(3)
  })

  it('counts array has one slot per choice even if nobody answered', () => {
    const { room } = startedGame()
    expectOk(room.next())
    expect(room.toHostView().reveal).toEqual({ correctIndex: 1, counts: [0, 0, 0, 0] })
  })

  it('reveal is null outside the reveal phase', () => {
    const { room } = startedGame()
    expect(room.toHostView().reveal).toBeNull()
    expectOk(room.next()) // reveal
    expectOk(room.next()) // leaderboard
    expect(room.toHostView().phase).toBe('leaderboard')
    expect(room.toHostView().reveal).toBeNull()
  })

  it('player sees whether they were right and the correct index after the round', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expectOk(room.answer(ids[1] ?? '', 0, Q0_WRONG))
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toEqual({
      correct: true,
      pointsGained: 1000,
      streak: 1,
      correctIndex: 1,
    })
    expect(room.toPlayerView(ids[1] ?? '').lastResult).toEqual({
      correct: false,
      pointsGained: 0,
      streak: 0,
      correctIndex: 1,
    })
  })

  it('player keeps the question and myAnswer in reveal', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, 2))
    expectOk(room.next())
    const view = room.toPlayerView(ids[0] ?? '')
    expect(view.phase).toBe('reveal')
    expect(view.question?.text).toBe('Q0?')
    expect(view.myAnswer).toBe(2)
  })
})

describe('FR-13 scoring inside the room', () => {
  it('awards points only when the round ends, not on answer', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expect(room.phase).toBe('question')
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(0)
    expect(room.toHostView().players.find((p) => p.id === ids[0])?.score).toBe(0)
    expectOk(room.next())
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(1000)
  })

  it('scores by response time measured with the clock', () => {
    const { room, clock, ids } = startedGame({ players: ['Alice', 'Bob', 'Carol'] })
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    clock.advance(5_000)
    expectOk(room.answer(ids[1] ?? '', 0, Q0_CORRECT))
    clock.advance(5_000)
    expectOk(room.answer(ids[2] ?? '', 0, Q0_CORRECT))
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(1000)
    expect(room.toPlayerView(ids[1] ?? '').score).toBe(750)
    expect(room.toPlayerView(ids[2] ?? '').score).toBe(500)
  })

  it('gives 0 points for a wrong answer', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_WRONG))
    expectOk(room.next())
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(0)
  })

  it('gives 0 points and streak 0 to a player who did not answer', () => {
    const { room, clock, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    clock.advance(Q0_LIMIT_MS)
    room.tick()
    expect(room.toPlayerView(ids[1] ?? '').lastResult).toEqual({
      correct: false,
      pointsGained: 0,
      streak: 0,
      correctIndex: 1,
    })
    expect(room.toPlayerView(ids[1] ?? '').myAnswer).toBeNull()
  })

  it('accumulates score across questions', () => {
    const { room, ids } = startedGame({ players: ['Alice'] })
    expectOk(room.answer(ids[0] ?? '', 0, 1)) // Q0 correct = 1000
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 1, 0)) // Q1 correct = 0, streak 2 -> 1100
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(2100)
  })

  it('grows the streak bonus by 100 per correct answer and caps it at +500', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(8), players: ['Alice'] })
    const gained: number[] = []
    const streaks: number[] = []
    for (let q = 0; q < 8; q++) {
      expectOk(room.answer(ids[0] ?? '', q, 0))
      const result = room.toPlayerView(ids[0] ?? '').lastResult
      gained.push(result?.pointsGained ?? -1)
      streaks.push(result?.streak ?? -1)
      if (q < 7) nextQuestion(room)
    }
    expect(gained).toEqual([1000, 1100, 1200, 1300, 1400, 1500, 1500, 1500])
    expect(streaks).toEqual([1, 2, 3, 4, 5, 6, 7, 8])
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(1000 + 1100 + 1200 + 1300 + 1400 + 1500 * 3)
  })

  it('a wrong answer resets the streak', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(4), players: ['Alice'] })
    expectOk(room.answer(ids[0] ?? '', 0, 0)) // 1000, streak 1
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 1, 0)) // 1100, streak 2
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 2, 3)) // wrong
    expect(room.toPlayerView(ids[0] ?? '').lastResult?.streak).toBe(0)
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 3, 0))
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toMatchObject({
      pointsGained: 1000,
      streak: 1,
    })
  })

  it('not answering resets the streak', () => {
    const { room, clock, ids } = startedGame({ quiz: makeQuiz(3), players: ['Alice', 'Bob'] })
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expectOk(room.answer(ids[1] ?? '', 0, 0))
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 1, 0)) // Alice streak 2
    clock.advance(10_000)
    room.tick() // Bob skipped Q1
    expect(room.toPlayerView(ids[1] ?? '').lastResult?.streak).toBe(0)
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 2, 0))
    expectOk(room.answer(ids[1] ?? '', 2, 0))
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toMatchObject({
      pointsGained: 1200,
      streak: 3,
    })
    expect(room.toPlayerView(ids[1] ?? '').lastResult).toMatchObject({
      pointsGained: 1000,
      streak: 1,
    })
  })

  it('keeps streaks independent per player', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(2) })
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expectOk(room.answer(ids[1] ?? '', 0, 3))
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 1, 0))
    expectOk(room.answer(ids[1] ?? '', 1, 0))
    expect(room.toPlayerView(ids[0] ?? '').lastResult?.streak).toBe(2)
    expect(room.toPlayerView(ids[1] ?? '').lastResult?.streak).toBe(1)
  })
})

describe('FR-14 leaderboard', () => {
  function playedRound() {
    // Q0 correct = 1. Alice/Bob 1000 (tie), Carol 750, Dave wrong -> 0
    const game = startedGame({ players: ['Bob', 'Alice', 'Carol', 'Dave'] })
    const [bob, alice, carol, dave] = game.ids
    expectOk(game.room.answer(bob ?? '', 0, Q0_CORRECT))
    expectOk(game.room.answer(alice ?? '', 0, Q0_CORRECT))
    game.clock.advance(5_000)
    expectOk(game.room.answer(carol ?? '', 0, Q0_CORRECT))
    expectOk(game.room.answer(dave ?? '', 0, Q0_WRONG))
    return { ...game, bob, alice, carol, dave }
  }

  it('sorts by score desc, then nickname asc, with competition ranking (1,1,3,4)', () => {
    const { room } = playedRound()
    expect(
      room.toHostView().leaderboard.map(({ nickname, score, rank }) => [nickname, score, rank]),
    ).toEqual([
      ['Alice', 1000, 1],
      ['Bob', 1000, 1],
      ['Carol', 750, 3],
      ['Dave', 0, 4],
    ])
  })

  it('leaderboard entries carry player ids', () => {
    const { room, alice } = playedRound()
    expect(room.toHostView().leaderboard[0]?.playerId).toBe(alice)
  })

  it('skips ranks after a tie of three (1,1,1,4)', () => {
    const { room, ids } = startedGame({ players: ['C', 'B', 'A', 'D'] })
    for (const id of ids.slice(0, 3)) expectOk(room.answer(id, 0, Q0_CORRECT))
    expectOk(room.answer(ids[3] ?? '', 0, Q0_WRONG))
    expect(room.toHostView().leaderboard.map((e) => [e.nickname, e.rank])).toEqual([
      ['A', 1],
      ['B', 1],
      ['C', 1],
      ['D', 4],
    ])
  })

  it('ranks everyone 1 when all scores are 0', () => {
    const { room } = startedGame({ players: ['Zed', 'Amy'] })
    expectOk(room.next())
    expect(room.toHostView().leaderboard.map((e) => [e.nickname, e.rank])).toEqual([
      ['Amy', 1],
      ['Zed', 1],
    ])
  })

  it('a tie in the middle: 1,2,2,4', () => {
    const { room, clock, ids } = startedGame({ players: ['A', 'B', 'C', 'D'] })
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT)) // 1000
    clock.advance(5_000)
    expectOk(room.answer(ids[1] ?? '', 0, Q0_CORRECT)) // 750
    expectOk(room.answer(ids[2] ?? '', 0, Q0_CORRECT)) // 750
    expectOk(room.answer(ids[3] ?? '', 0, Q0_WRONG)) // 0
    expect(room.toHostView().leaderboard.map((e) => e.rank)).toEqual([1, 2, 2, 4])
  })

  it('players see their own rank and the total player count', () => {
    const { room, bob, alice, carol, dave } = playedRound()
    expect(room.toPlayerView(alice ?? '').rank).toBe(1)
    expect(room.toPlayerView(bob ?? '').rank).toBe(1)
    expect(room.toPlayerView(carol ?? '').rank).toBe(3)
    expect(room.toPlayerView(dave ?? '').rank).toBe(4)
    expect(room.toPlayerView(dave ?? '').totalPlayers).toBe(4)
  })

  it('host players list carries scores', () => {
    const { room } = playedRound()
    const scores = Object.fromEntries(room.toHostView().players.map((p) => [p.nickname, p.score]))
    expect(scores).toEqual({ Alice: 1000, Bob: 1000, Carol: 750, Dave: 0 })
  })

  it('ranking reorders as cumulative scores change', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(2), players: ['Alice', 'Bob'] })
    expectOk(room.answer(ids[0] ?? '', 0, 0)) // Alice 1000
    expectOk(room.answer(ids[1] ?? '', 0, 3)) // Bob 0
    expect(room.toHostView().leaderboard[0]?.nickname).toBe('Alice')
    nextQuestion(room)
    expectOk(room.answer(ids[1] ?? '', 1, 0)) // Bob 1000
    room.next() // end round: Alice skipped -> 0
    const board = room.toHostView().leaderboard
    expect(board.map((e) => [e.nickname, e.score, e.rank])).toEqual([
      ['Alice', 1000, 1],
      ['Bob', 1000, 1],
    ])
  })
})

describe('FR-15 finished', () => {
  it('shows the full leaderboard to the host and final ranks to players', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(1), players: ['Alice', 'Bob', 'Carol'] })
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    expectOk(room.answer(ids[1] ?? '', 0, 3))
    expectOk(room.answer(ids[2] ?? '', 0, 3))
    expectOk(room.next())
    expect(room.phase).toBe('finished')
    const host = room.toHostView()
    expect(host.phase).toBe('finished')
    expect(host.leaderboard.map((e) => [e.nickname, e.rank])).toEqual([
      ['Alice', 1],
      ['Bob', 2],
      ['Carol', 2],
    ])
    expect(room.toPlayerView(ids[0] ?? '').rank).toBe(1)
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(1000)
    expect(room.toPlayerView(ids[2] ?? '').rank).toBe(2)
  })

  it('has no running round', () => {
    const { room } = startedGame({ quiz: makeQuiz(1) })
    expectOk(room.next())
    expectOk(room.next())
    expect(room.roundEndsAt).toBeNull()
  })
})

describe('lastResult lifecycle', () => {
  it('is null in the lobby', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toBeNull()
  })

  it('is null during the first question', () => {
    const { room, ids } = startedGame()
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toBeNull()
  })

  it('stays null while the player has answered but the round is running', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toBeNull()
  })

  it('is present in reveal and stays in leaderboard', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expectOk(room.next())
    const inReveal = room.toPlayerView(ids[0] ?? '').lastResult
    expect(inReveal).toEqual({ correct: true, pointsGained: 1000, streak: 1, correctIndex: 1 })
    expectOk(room.next())
    expect(room.phase).toBe('leaderboard')
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toEqual(inReveal)
  })

  it('goes back to null when the next question starts', () => {
    const { room, ids } = startedGame({ players: ['Alice'] })
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    nextQuestion(room)
    expect(room.phase).toBe('question')
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toBeNull()
  })

  it('is present in finished for the last round', () => {
    const { room, ids } = startedGame({ quiz: makeQuiz(2), players: ['Alice'] })
    expectOk(room.answer(ids[0] ?? '', 0, 0))
    nextQuestion(room)
    expectOk(room.answer(ids[0] ?? '', 1, 3)) // wrong on the last question
    expectOk(room.next())
    expect(room.phase).toBe('finished')
    expect(room.toPlayerView(ids[0] ?? '').lastResult).toEqual({
      correct: false,
      pointsGained: 0,
      streak: 0,
      correctIndex: 0,
    })
  })
})

describe('FR-16 reconnect', () => {
  it('players are connected by default', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(room.toHostView().players[0]?.connected).toBe(true)
  })

  it('setConnected is reflected in the host view', () => {
    const { room, ids } = createGame({ players: ['Alice', 'Bob'] })
    room.setConnected(ids[0] ?? '', false)
    const connected = Object.fromEntries(
      room.toHostView().players.map((p) => [p.nickname, p.connected]),
    )
    expect(connected).toEqual({ Alice: false, Bob: true })
    room.setConnected(ids[0] ?? '', true)
    expect(room.toHostView().players[0]?.connected).toBe(true)
  })

  it('setConnected on an unknown player does not throw or add anyone', () => {
    const { room } = createGame({ players: ['Alice'] })
    expect(() => room.setConnected('nobody', false)).not.toThrow()
    expect(room.toHostView().players).toHaveLength(1)
  })

  it('a player keeps score, rank and answer across a disconnect', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    room.setConnected(ids[0] ?? '', false)
    room.setConnected(ids[0] ?? '', true)
    expect(room.toPlayerView(ids[0] ?? '').myAnswer).toBe(Q0_CORRECT)
    expectOk(room.next())
    room.setConnected(ids[0] ?? '', false)
    room.setConnected(ids[0] ?? '', true)
    expect(room.toPlayerView(ids[0] ?? '').score).toBe(1000)
    expect(room.toPlayerView(ids[0] ?? '').rank).toBe(1)
  })

  it('a disconnected player can still be viewed and still answer', () => {
    const { room, ids } = startedGame()
    room.setConnected(ids[0] ?? '', false)
    expect(room.hasPlayer(ids[0] ?? '')).toBe(true)
    expect(() => room.toPlayerView(ids[0] ?? '')).not.toThrow()
    expect(room.answer(ids[0] ?? '', 0, Q0_CORRECT).ok).toBe(true)
  })

  it('a disconnected player who answered is still counted in answeredCount and reveal counts', () => {
    const { room, ids } = startedGame({ players: ['Alice', 'Bob', 'Carol'] })
    expectOk(room.answer(ids[0] ?? '', 0, 1))
    room.setConnected(ids[0] ?? '', false)
    expect(room.toHostView().answeredCount).toBe(1)
    room.setConnected(ids[2] ?? '', false)
    expectOk(room.answer(ids[1] ?? '', 0, 1))
    expect(room.phase).toBe('reveal')
    expect(room.toHostView().reveal?.counts).toEqual([0, 2, 0, 0])
  })
})

describe('NFR-1 the correct answer never reaches a player before reveal', () => {
  it('PlayerView JSON has no correctIndex during question', () => {
    const { room, ids } = startedGame()
    for (const id of ids) {
      expect(JSON.stringify(room.toPlayerView(id))).not.toContain('correctIndex')
    }
  })

  it('PlayerView JSON has no correctIndex in the lobby', () => {
    const { room, ids } = createGame({ players: ['Alice'] })
    expect(JSON.stringify(room.toPlayerView(ids[0] ?? ''))).not.toContain('correctIndex')
  })

  it('PlayerView JSON has no correctIndex after the player answered but before the round ends', () => {
    const { room, ids } = startedGame()
    expectOk(room.answer(ids[0] ?? '', 0, Q0_CORRECT))
    expect(room.phase).toBe('question')
    expect(JSON.stringify(room.toPlayerView(ids[0] ?? ''))).not.toContain('correctIndex')
  })

  it('PlayerView JSON has no correctIndex during the second question after a first reveal', () => {
    const { room, ids } = startedGame()
    expectOk(room.next())
    expect(JSON.stringify(room.toPlayerView(ids[0] ?? ''))).toContain('correctIndex')
    expectOk(room.next())
    expectOk(room.next())
    expect(room.phase).toBe('question')
    expect(JSON.stringify(room.toPlayerView(ids[0] ?? ''))).not.toContain('correctIndex')
  })

  it('PlayerView question does not contain choices texts, only choicesCount', () => {
    const { room, ids } = startedGame()
    const question = room.toPlayerView(ids[0] ?? '').question
    expect(question).not.toBeNull()
    expect(Object.keys(question ?? {}).sort()).toEqual(
      ['choicesCount', 'endsAt', 'startedAt', 'text', 'timeLimitSec'].sort(),
    )
  })

  it('HostView during question exposes no correctIndex (the projector is visible to players)', () => {
    const { room } = startedGame()
    expect(JSON.stringify(room.toHostView())).not.toContain('correctIndex')
    expect(room.toHostView().question).not.toHaveProperty('correctIndex')
  })

  it('PlayerView exposes correctIndex only via lastResult after the round', () => {
    const { room, ids } = startedGame()
    expectOk(room.next())
    const view = room.toPlayerView(ids[0] ?? '')
    expect(view.lastResult?.correctIndex).toBe(1)
    expect(view.question).not.toHaveProperty('correctIndex')
  })
})

describe('NFR-2 / ADR-0005 snapshots carry server time', () => {
  it('serverNow equals clock.now() in both views and follows the clock', () => {
    const { room, clock, ids } = startedGame()
    expect(room.toHostView().serverNow).toBe(START_TIME)
    expect(room.toPlayerView(ids[0] ?? '').serverNow).toBe(START_TIME)
    clock.advance(1234)
    expect(room.toHostView().serverNow).toBe(START_TIME + 1234)
    expect(room.toPlayerView(ids[0] ?? '').serverNow).toBe(START_TIME + 1234)
  })

  it('views are snapshots: mutating a returned view does not affect the room', () => {
    const { room } = startedGame()
    const view = room.toHostView()
    view.players.length = 0
    view.leaderboard.length = 0
    expect(room.toHostView().players).toHaveLength(2)
  })
})
