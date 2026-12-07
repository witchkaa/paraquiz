import { type Browser, type BrowserContext, expect, type Page, test } from '@playwright/test'

/**
 * Acceptance scenario from docs/spec.md §6:
 * host + 3 players in separate browser contexts (phones at 360 px, NFR-5), a full 2-question game,
 * one player reloads mid-game (FR-16), the host reloads mid-question (FR-17),
 * podium + question analytics at the end (FR-15, FR-18).
 * Every WebSocket frame a player receives is recorded: none sent during `question` may carry the key (NFR-1).
 */

const QUIZ = {
  title: 'E2E: столиці',
  questions: [
    {
      text: 'Столиця Франції?',
      choices: ['Берлін', 'Париж', 'Рим', 'Мадрид'],
      correctIndex: 1,
      timeLimitSec: 20,
    },
    { text: 'Столиця Італії?', choices: ['Рим', 'Мілан'], correctIndex: 0, timeLimitSec: 20 },
  ],
}

interface PlayerTab {
  context: BrowserContext
  page: Page
  /** every WebSocket frame this tab received, across reloads */
  frames: string[]
}

async function joinAsPlayer(browser: Browser, pin: string, nickname: string): Promise<PlayerTab> {
  const context = await browser.newContext({ viewport: { width: 360, height: 740 } }) // NFR-5 phone
  const page = await context.newPage()
  const frames: string[] = []
  page.on('websocket', (ws) => {
    ws.on('framereceived', ({ payload }) => {
      frames.push(typeof payload === 'string' ? payload : payload.toString('utf8'))
    })
  })
  await page.goto(`/play?pin=${pin}`)
  await expect(page.getByTestId('join-pin')).toHaveValue(pin) // QR code link prefills the PIN
  await page.getByTestId('join-nickname').fill(nickname)
  await page.getByTestId('join-submit').click()
  await expect(page.getByTestId('lobby-wait')).toBeVisible()
  return { context, page, frames }
}

/** player:state frames whose phase is `question` (the window in which the key must stay on the server) */
function questionFrames(frames: string[]): string[] {
  return frames.filter((raw) => {
    const msg = JSON.parse(raw) as { type?: string; payload?: { phase?: string } }
    return msg.type === 'player:state' && msg.payload?.phase === 'question'
  })
}

const scoreOf = async (page: Page) =>
  Number(((await page.getByTestId('score').textContent()) ?? '').replace(/\D/g, ''))

test('full game: host and three phones, player and host reload mid-game, no key in question frames, podium and analytics', async ({
  browser,
  page: host,
  request,
}) => {
  const created = await request.post('/api/quizzes', { data: QUIZ })
  expect(created.status()).toBe(201)
  const quiz = (await created.json()) as { id: string }

  // Host starts the quiz and gets a PIN
  await host.goto('/host')
  await host.getByTestId(`start-quiz-${quiz.id}`).click()
  const pin = ((await host.getByTestId('pin').textContent()) ?? '').replace(/\D/g, '')
  expect(pin).toMatch(/^\d{6}$/)

  const players: PlayerTab[] = []
  for (const nick of ['Alice', 'Bob', 'Carol']) players.push(await joinAsPlayer(browser, pin, nick))
  const [alice, bob, carol] = players.map((p) => p.page) as [Page, Page, Page]

  await expect(host.getByTestId('player-list')).toContainText('Carol')
  await host.getByTestId('start-game').click()

  // Q1: Alice correct fast, Bob wrong, Carol correct later -> auto-reveal when all answered (FR-11)
  await expect(host.getByTestId('question-text')).toHaveText(QUIZ.questions[0]?.text ?? '')
  for (const p of [alice, bob, carol]) await expect(p.getByTestId('player-question')).toBeVisible()
  await expect(alice.getByTestId('answer-3')).toBeVisible() // 4 choices -> 4 buttons
  await alice.getByTestId('answer-1').click()
  await bob.getByTestId('answer-0').click()
  await carol.waitForTimeout(1500)
  await carol.getByTestId('answer-1').click()

  await expect(host.getByTestId('reveal')).toBeVisible()
  await expect(alice.getByTestId('result-correct')).toBeVisible()
  await expect(bob.getByTestId('result-wrong')).toBeVisible()
  await expect(carol.getByTestId('result-correct')).toBeVisible()
  const aliceQ1 = await scoreOf(alice)
  const carolQ1 = await scoreOf(carol)
  expect(aliceQ1).toBeGreaterThan(carolQ1) // faster correct answer earns more (FR-13)
  expect(await scoreOf(bob)).toBe(0)

  await host.getByTestId('next').click()
  await expect(host.getByTestId('leaderboard')).toBeVisible()

  // FR-16: Carol reloads the page and comes back with the same score
  await carol.reload()
  await expect(carol.getByTestId('rank')).toBeVisible()
  expect(await scoreOf(carol)).toBe(carolQ1)

  // Q2: 2 choices -> only 2 buttons on the phone
  await host.getByTestId('next').click()
  await expect(host.getByTestId('question-text')).toHaveText(QUIZ.questions[1]?.text ?? '')

  // FR-17: the host reloads the page mid-question and keeps controlling the room
  await host.reload()
  await expect(host.getByTestId('question-text')).toHaveText(QUIZ.questions[1]?.text ?? '')
  await expect(host.getByTestId('answered-count')).toContainText('0/3')

  await expect(bob.getByTestId('answer-1')).toBeVisible()
  await expect(bob.getByTestId('answer-2')).toHaveCount(0)
  await alice.getByTestId('answer-0').click()
  await bob.getByTestId('answer-0').click()
  await carol.getByTestId('answer-1').click()
  await expect(host.getByTestId('reveal')).toBeVisible()

  await host.getByTestId('next').click() // last question -> finished
  await expect(host.getByTestId('podium')).toContainText('Alice')
  await expect(alice.getByTestId('final-rank')).toContainText('1')

  // FR-18: analytics tab with one row per question; small sample warning (3 < 10 participants)
  await host.getByTestId('tab-analytics').click()
  await expect(host.getByTestId('analytics-table')).toBeVisible()
  await expect(host.getByTestId('analytics-row-0')).toBeVisible()
  await expect(host.getByTestId('analytics-row-1')).toBeVisible()
  await expect(host.getByTestId('analytics-warning')).toBeVisible()

  // NFR-1: no frame a phone received during a question carries the answer key
  for (const p of players) {
    const during = questionFrames(p.frames)
    expect(during.length).toBeGreaterThan(0) // the check is not vacuous
    for (const frame of during) expect(frame).not.toContain('correctIndex')
  }

  for (const p of players) await p.context.close()
})
