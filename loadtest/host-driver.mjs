// Load-test host driver (ADR-0016). Plays the HOST for R rooms through the real WebSocket protocol:
//   1. creates rooms and writes their PINs to loadtest/out/pins.json (k6 players read it),
//   2. waits until every room has the expected number of players,
//   3. runs the game: start -> (auto-reveal / deadline) -> next ... -> finished,
//   4. records host-side metrics into loadtest/out/host-metrics.json.
// Usage: node loadtest/host-driver.mjs --base http://localhost:8080 --rooms 4 --players 500 --quiz <id>
import { mkdirSync, writeFileSync } from 'node:fs'
import { parseArgs } from 'node:util'

const { values: opt } = parseArgs({
  options: {
    base: { type: 'string', default: 'http://localhost:8080' },
    rooms: { type: 'string', default: '4' },
    players: { type: 'string', default: '500' },
    quiz: { type: 'string' },
    'join-timeout': { type: 'string', default: '180' },
  },
})
const ROOMS = Number(opt.rooms)
const PLAYERS = Number(opt.players)
const wsUrl = `${opt.base.replace(/^http/, 'ws')}/ws`
mkdirSync(new URL('./out/', import.meta.url), { recursive: true })
const BUSY_RETRY_MS = [100, 250, 500]
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function pickQuiz() {
  if (opt.quiz) return opt.quiz
  const list = await (await fetch(`${opt.base}/api/quizzes`)).json()
  if (!list.length) throw new Error('no quizzes on the server')
  return list[0].id
}

function hostConnection() {
  const ws = new WebSocket(wsUrl)
  let nextId = 1
  const pending = new Map()
  const listeners = new Set()
  ws.addEventListener('message', (e) => {
    const msg = JSON.parse(e.data)
    if (msg.type === 'sys:ping') ws.send(JSON.stringify({ type: 'sys:pong', payload: msg.payload }))
    else if (msg.type === 'ack') pending.get(msg.id)?.(msg.result)
    else for (const l of listeners) l(msg)
  })
  const opened = new Promise((res, rej) => {
    ws.addEventListener('open', res, { once: true })
    ws.addEventListener('error', rej, { once: true })
  })
  return {
    opened,
    on: (l) => listeners.add(l),
    send: async (type, payload) => {
      // ROOM_BUSY means nothing was applied: retry with jittered backoff (review R5)
      for (let attempt = 0; ; attempt++) {
        const result = await new Promise((res) => {
          const id = nextId++
          pending.set(id, res)
          ws.send(JSON.stringify({ type, id, payload }))
        })
        if (result.ok || result.error !== 'ROOM_BUSY' || attempt >= BUSY_RETRY_MS.length)
          return result
        await sleep(BUSY_RETRY_MS[attempt] * (0.7 + 0.6 * Math.random()))
      }
    },
    close: () => ws.close(),
  }
}

/** Every room's PIN, expected and current player count, printed when the join phase times out. */
function roomCounts(rooms) {
  return rooms
    .map((r) => `room ${r.index} pin ${r.pin}: ${r.players()}/${r.expected} players`)
    .join('\n')
}

async function runRoom(quizId, index, expected, metrics) {
  const conn = hostConnection()
  await conn.opened
  const created = await conn.send('host:create', { quizId })
  if (!created.ok) throw new Error(`host:create failed: ${created.error}`)
  const auth = { pin: created.pin, hostToken: created.hostToken }
  let view = null
  let resolveChange
  conn.on((m) => {
    if (m.type !== 'host:state') return
    view = m.payload
    resolveChange?.()
  })
  const waitFor = async (pred, timeoutMs) => {
    const end = Date.now() + timeoutMs
    while (!(view && pred(view))) {
      if (Date.now() > end) throw new Error(`room ${index}: timeout in phase ${view?.phase}`)
      await new Promise((r) => {
        resolveChange = r
        setTimeout(r, 200)
      })
    }
    return view
  }
  // host:next names the screen it advances from; a stale one gets INVALID_STATE (review R8)
  const next = async () => {
    const res = await conn.send('host:next', {
      ...auth,
      expectedPhase: view.phase,
      expectedQuestionIndex: view.questionIndex,
    })
    // the waitFor after it times out if the room really did not move
    if (!res.ok) console.warn(`room ${index}: host:next from ${view.phase}: ${res.error}`)
  }
  return {
    index,
    pin: created.pin,
    expected,
    players: () => view?.players.length ?? 0,
    async play(allRooms) {
      try {
        await waitFor((v) => v.players.length >= expected, Number(opt['join-timeout']) * 1000)
      } catch (e) {
        console.error(`join timeout in room ${index}. Player counts:\n${roomCounts(allRooms)}`)
        throw e
      }
      metrics.joined += view.players.length
      const startAck = await conn.send('host:start', auth)
      if (!startAck.ok) throw new Error(`host:start failed: ${startAck.error}`)
      while (true) {
        const v = await waitFor((x) => x.phase === 'reveal' || x.phase === 'finished', 180_000)
        if (v.phase === 'finished') break
        metrics.rounds.push({
          room: index,
          question: v.questionIndex,
          answered: v.answeredCount,
          players: v.players.length,
          revealAfterMs: view.serverNow - v.question.startedAt,
        })
        await sleep(1000)
        await next() // reveal -> leaderboard (or finished)
        const after = await waitFor(
          (x) => x.phase === 'leaderboard' || x.phase === 'finished',
          30_000,
        )
        if (after.phase === 'finished') break
        await sleep(1000)
        await next() // leaderboard -> next question
        await waitFor((x) => x.phase === 'question', 30_000)
      }
      metrics.finishedRooms += 1
      metrics.analytics.push(
        view.analytics
          ? { room: index, participants: view.analytics.participants, kr20: view.analytics.kr20 }
          : null,
      )
      conn.close()
    },
  }
}

const quizId = await pickQuiz()
const perRoom = Math.floor(PLAYERS / ROOMS)
const metrics = {
  startedAt: new Date().toISOString(),
  rooms: ROOMS,
  players: PLAYERS,
  joined: 0,
  finishedRooms: 0,
  rounds: [],
  analytics: [],
}
const rooms = []
for (let i = 0; i < ROOMS; i++)
  rooms.push(
    await runRoom(quizId, i, i < ROOMS - 1 ? perRoom : PLAYERS - perRoom * (ROOMS - 1), metrics),
  )
writeFileSync(new URL('./out/pins.json', import.meta.url), JSON.stringify(rooms.map((r) => r.pin)))
console.log(`created ${ROOMS} rooms: ${rooms.map((r) => r.pin).join(', ')} — start k6 now`)
await Promise.all(rooms.map((r) => r.play(rooms)))
metrics.finishedAt = new Date().toISOString()
writeFileSync(new URL('./out/host-metrics.json', import.meta.url), JSON.stringify(metrics, null, 2))
console.log(
  `done: ${metrics.finishedRooms}/${ROOMS} rooms finished, ${metrics.joined} players joined`,
)
