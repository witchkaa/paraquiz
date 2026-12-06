import { execSync } from 'node:child_process'
import { expect, test } from '@playwright/test'

/**
 * NFR-9 failover against the docker compose cluster (nginx -> server-1, server-2 -> Redis).
 * Kills server-1 in the middle of a question: clients on it reconnect through nginx to server-2,
 * rejoin by token, and the game continues with scores intact.
 *   docker compose up -d --wait && FAILOVER=1 E2E_PORT=8080 npx playwright test e2e/failover.spec.ts
 */
test.skip(
  !process.env.FAILOVER,
  'needs the docker compose cluster; set FAILOVER=1 and E2E_PORT=8080',
)

const compose = (cmd: string) => execSync(`docker compose ${cmd}`, { stdio: 'pipe' }).toString()

test('game survives killing a server instance mid-question', async ({
  browser,
  page: host,
  request,
}) => {
  test.setTimeout(120_000)
  const quiz = await (
    await request.post('/api/quizzes', {
      data: {
        title: 'E2E: failover',
        questions: [
          { text: 'Q1', choices: ['a', 'b'], correctIndex: 0, timeLimitSec: 60 },
          { text: 'Q2', choices: ['a', 'b'], correctIndex: 1, timeLimitSec: 60 },
        ],
      },
    })
  ).json()

  await host.goto('/host')
  await host.getByTestId(`start-quiz-${quiz.id}`).click()
  const pin = ((await host.getByTestId('pin').textContent()) ?? '').replace(/\D/g, '')

  const players = []
  for (const nick of ['P1', 'P2', 'P3', 'P4']) {
    const ctx = await browser.newContext()
    const p = await ctx.newPage()
    await p.goto(`/play?pin=${pin}`)
    await p.getByTestId('join-nickname').fill(nick)
    await p.getByTestId('join-submit').click()
    await expect(p.getByTestId('lobby-wait')).toBeVisible()
    players.push(p)
  }
  await host.getByTestId('start-game').click()
  for (const p of players) await expect(p.getByTestId('player-question')).toBeVisible()

  // Two players answer before the crash
  await players[0]?.getByTestId('answer-0').click()
  await players[1]?.getByTestId('answer-1').click()
  await expect(host.getByTestId('answered-count')).toContainText('2')

  compose('kill server-1') // ~half of the sockets (host and/or players) die here
  try {
    // The other two answer after the crash: their clients reconnect to server-2 and rejoin
    await players[2]?.getByTestId('answer-0').click()
    await players[3]?.getByTestId('answer-0').click()
    await expect(host.getByTestId('reveal')).toBeVisible({ timeout: 30_000 })
    for (const i of [0, 2, 3])
      await expect(players[i]?.getByTestId('result-correct') ?? host).toBeVisible()
    await expect(players[1]?.getByTestId('result-wrong') ?? host).toBeVisible()

    // The game continues to the end on the surviving instance
    await host.getByTestId('next').click()
    await host.getByTestId('next').click()
    for (const p of players) await p.getByTestId('answer-1').click()
    await expect(host.getByTestId('reveal')).toBeVisible()
    await host.getByTestId('next').click()
    await expect(host.getByTestId('podium')).toBeVisible()
    // P1 answered both questions correctly and first
    await expect(players[0]?.getByTestId('final-rank') ?? host).toContainText('1-й')
  } finally {
    compose('start server-1')
  }
})
