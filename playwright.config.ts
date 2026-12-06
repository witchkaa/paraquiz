import { defineConfig, devices } from '@playwright/test'

/**
 * E2E runs against the real Java server (memory profile) serving the built web app.
 * `npm run build` must have produced server/build/libs/paraquiz-server.jar with the web dist inside.
 */
const PORT = Number(process.env.E2E_PORT ?? 3100)

export default defineConfig({
  testDir: 'e2e',
  timeout: 90_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  retries: process.env.CI ? 1 : 0,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: `http://localhost:${PORT}`,
    trace: 'retain-on-failure',
    video: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: {
    command: `java -jar server/build/libs/paraquiz-server.jar --server.port=${PORT} --paraquiz.data-dir=build/e2e-data`,
    url: `http://localhost:${PORT}/api/health`,
    reuseExistingServer: !process.env.CI,
    timeout: 60_000,
  },
})
