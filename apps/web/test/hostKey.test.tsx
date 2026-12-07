import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { QuizEditorPage } from '../src/host/QuizEditorPage.tsx'
import { QuizListPage } from '../src/host/QuizListPage.tsx'
import { getHostAccessKey, getHostToken, setHostAccessKey } from '../src/lib/session.ts'

const sendMock = vi.hoisted(() => vi.fn())
vi.mock('../src/lib/connection.ts', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/lib/connection.ts')>()
  return { ...actual, send: sendMock }
})

const QUIZ_ID = 'q1'
const CREATED = { ok: true, pin: '123456', hostToken: 'h'.repeat(32) }
const DENIED = { ok: false, error: 'NOT_AUTHORIZED' }

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

function renderAt(url: string) {
  render(
    <MemoryRouter initialEntries={[url]}>
      <Routes>
        <Route path="/host" element={<QuizListPage />} />
        <Route path="/host/new" element={<QuizEditorPage />} />
        <Route path="/host/game/:pin" element={<p data-testid="game-page">гра</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

function type(testId: string, value: string) {
  fireEvent.change(screen.getByTestId(testId), { target: { value } })
}

let fetchMock: ReturnType<typeof vi.fn>

beforeEach(() => {
  fetchMock = vi.fn(async () => json(200, [{ id: QUIZ_ID, title: 'Демо', questionCount: 3 }]))
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  sendMock.mockReset()
  vi.unstubAllGlobals()
  window.sessionStorage.clear()
})

describe('host key (review R1)', () => {
  describe('starting a game (host:create)', () => {
    it('without HOST_KEY on the server: no form, no key in the payload', async () => {
      sendMock.mockResolvedValueOnce(CREATED)
      renderAt('/host')
      fireEvent.click(await screen.findByTestId(`start-quiz-${QUIZ_ID}`))
      await screen.findByTestId('game-page')
      expect(sendMock).toHaveBeenCalledWith('host:create', { quizId: QUIZ_ID })
      expect(screen.queryByTestId('host-key-form')).toBeNull()
    })

    it('asks for the key once on NOT_AUTHORIZED, stores it and retries with it', async () => {
      sendMock.mockResolvedValueOnce(DENIED).mockResolvedValueOnce(CREATED)
      renderAt('/host')
      fireEvent.click(await screen.findByTestId(`start-quiz-${QUIZ_ID}`))
      await screen.findByTestId('host-key-form')
      expect(screen.queryByTestId('host-key-error')).toBeNull() // first ask, nothing was wrong yet
      type('host-key-input', ' secret-key ')
      fireEvent.click(screen.getByTestId('host-key-submit'))
      await screen.findByTestId('game-page')
      expect(sendMock).toHaveBeenLastCalledWith('host:create', {
        quizId: QUIZ_ID,
        hostKey: 'secret-key',
      })
      expect(getHostAccessKey()).toBe('secret-key')
      expect(getHostToken('123456')).toBe('h'.repeat(32))
    })

    it('sends a stored key right away and asks again only when it is rejected', async () => {
      setHostAccessKey('old-key')
      sendMock.mockResolvedValueOnce(DENIED).mockResolvedValueOnce(CREATED)
      renderAt('/host')
      fireEvent.click(await screen.findByTestId(`start-quiz-${QUIZ_ID}`))
      await screen.findByTestId('host-key-error')
      expect(sendMock).toHaveBeenCalledWith('host:create', { quizId: QUIZ_ID, hostKey: 'old-key' })
      expect(getHostAccessKey()).toBeNull()
      type('host-key-input', 'new-key')
      fireEvent.click(screen.getByTestId('host-key-submit'))
      await screen.findByTestId('game-page')
      expect(getHostAccessKey()).toBe('new-key')
    })

    it('cancelling the form stops quietly', async () => {
      sendMock.mockResolvedValueOnce(DENIED)
      renderAt('/host')
      fireEvent.click(await screen.findByTestId(`start-quiz-${QUIZ_ID}`))
      await screen.findByTestId('host-key-form')
      fireEvent.click(screen.getByRole('button', { name: 'Скасувати' }))
      await waitFor(() => expect(screen.queryByTestId('host-key-form')).toBeNull())
      expect(sendMock).toHaveBeenCalledTimes(1)
      expect(screen.queryByRole('alert')).toBeNull()
    })
  })

  describe('saving a quiz (POST /api/quizzes)', () => {
    function fillAndSave() {
      type('quiz-title', 'Квіз')
      type('question-text-0', 'Питання?')
      type('choice-0-0', 'Так')
      type('choice-0-1', 'Ні')
      fireEvent.click(screen.getByTestId('save-quiz'))
    }
    const keyHeader = (call: number) => {
      const init = fetchMock.mock.calls[call]?.[1] as RequestInit | undefined
      return (init?.headers as Record<string, string> | undefined)?.['X-Host-Key']
    }

    it('sends no X-Host-Key while the server does not ask for one', async () => {
      fetchMock.mockImplementation(async () => json(201, { id: 'new' }))
      renderAt('/host/new')
      fillAndSave()
      await waitFor(() => expect(fetchMock).toHaveBeenCalled())
      expect(keyHeader(0)).toBeUndefined()
    })

    it('on 401 asks for the key and re-sends with X-Host-Key', async () => {
      fetchMock
        .mockImplementationOnce(async () => json(401, { error: 'NOT_AUTHORIZED' }))
        .mockImplementation(async () => json(201, { id: 'new' }))
      renderAt('/host/new')
      fillAndSave()
      await screen.findByTestId('host-key-form')
      type('host-key-input', 'secret-key')
      fireEvent.click(screen.getByTestId('host-key-submit'))
      await waitFor(() => expect(keyHeader(1)).toBe('secret-key'))
      expect(keyHeader(0)).toBeUndefined()
      expect(getHostAccessKey()).toBe('secret-key')
    })

    it('shows the rate-limit message on 429', async () => {
      fetchMock.mockImplementation(async () => json(429, { error: 'RATE_LIMITED' }))
      renderAt('/host/new')
      fillAndSave()
      expect((await screen.findByRole('alert')).textContent).toContain('Забагато запитів')
    })
  })
})
