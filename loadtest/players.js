// k6 load test: N virtual players over real WebSockets (ADR-0016).
// Run via loadtest/run.sh, which starts the host driver first and passes the PINs.
//   k6 run -e BASE=ws://host.docker.internal:8080 -e PLAYERS=500 loadtest/players.js
import { check } from 'k6'
import { Counter, Rate, Trend } from 'k6/metrics'
import ws from 'k6/ws'

const BASE = __ENV.BASE || 'ws://localhost:8080'
const PLAYERS = Number(__ENV.PLAYERS || 500)
const PINS = JSON.parse(open('./out/pins.json'))

export const options = {
  scenarios: {
    players: {
      executor: 'per-vu-iterations',
      vus: PLAYERS,
      iterations: 1,
      maxDuration: '10m',
    },
  },
  thresholds: {
    answer_ack_ms: ['p(95)<150'], // NFR-4
    question_fanout_ms: ['p(95)<500'],
    ws_session_ok: ['rate>0.99'],
    answers_rejected: ['count<10'],
  },
}

const answerAck = new Trend('answer_ack_ms', true)
const fanout = new Trend('question_fanout_ms', true)
const joinAck = new Trend('join_ack_ms', true)
const sessionOk = new Rate('ws_session_ok')
const rejected = new Counter('answers_rejected')
const finished = new Counter('players_finished')
const joinRetries = new Counter('join_retries')
const joinFailed = new Counter('join_failed')

/** Backoff before re-sending a join answered with ROOM_BUSY (±30 % jitter is added per attempt). */
const JOIN_RETRY_MS = [100, 250, 500, 1000, 2000]

export default function () {
  const pin = PINS[(__VU - 1) % PINS.length]
  const nickname = `vu${__VU}`
  let nextId = 1
  const sent = {} // id -> { kind, at }
  const answered = {} // questionIndex -> true
  const seenQuestion = {}
  let done = false
  let joinAttempts = 0

  const res = ws.connect(`${BASE}/ws`, {}, (socket) => {
    const send = (type, payload, kind) => {
      const id = nextId++
      sent[id] = { kind, at: Date.now() }
      socket.send(JSON.stringify({ type, id, payload }))
    }
    const join = () => send('player:join', { pin, nickname }, 'join')
    socket.on('open', join)
    socket.on('message', (raw) => {
      const msg = JSON.parse(raw)
      if (msg.type === 'sys:ping') {
        socket.send(JSON.stringify({ type: 'sys:pong', payload: msg.payload }))
      } else if (msg.type === 'ack') {
        const req = sent[msg.id]
        if (!req) return
        const ms = Date.now() - req.at
        if (req.kind === 'join') joinAck.add(ms)
        if (req.kind === 'answer') {
          answerAck.add(ms)
          if (!msg.result.ok) rejected.add(1, { error: msg.result.error })
        }
        if (req.kind === 'join' && !msg.result.ok) {
          // ROOM_BUSY = the room lock was not free in time and nothing was applied: retry (review R5)
          if (msg.result.error === 'ROOM_BUSY' && joinAttempts < JOIN_RETRY_MS.length) {
            joinRetries.add(1)
            const base = JOIN_RETRY_MS[joinAttempts++]
            socket.setTimeout(join, base * (0.7 + 0.6 * Math.random()))
            return
          }
          console.error(
            `join failed ${pin} ${nickname}: ${msg.result.error} after ${joinAttempts} retries`,
          )
          joinFailed.add(1, { error: msg.result.error })
          socket.close()
        }
      } else if (msg.type === 'player:state') {
        const v = msg.payload
        if (v.phase === 'question' && v.question && !seenQuestion[v.questionIndex]) {
          seenQuestion[v.questionIndex] = true
          fanout.add(Date.now() - v.question.startedAt) // same host clock in this setup
        }
        if (v.phase === 'question' && v.myAnswer === null && !answered[v.questionIndex]) {
          answered[v.questionIndex] = true
          const qi = v.questionIndex
          const choices = v.question.choicesCount
          // human-like reaction time 0.5–4 s, random choice (some right, some wrong)
          socket.setTimeout(
            () =>
              send(
                'player:answer',
                { pin, questionIndex: qi, choiceIndex: Math.floor(Math.random() * choices) },
                'answer',
              ),
            500 + Math.random() * 3500,
          )
        }
        if (v.phase === 'finished' && !done) {
          done = true
          finished.add(1)
          socket.close()
        }
      }
    })
    socket.setTimeout(() => socket.close(), 9 * 60 * 1000)
  })
  sessionOk.add(res && res.status === 101 && done)
  check(res, { 'upgraded to websocket': (r) => r && r.status === 101 })
}
