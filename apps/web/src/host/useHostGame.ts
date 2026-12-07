import type { HostView } from '@paraquiz/shared'
import { useCallback, useEffect, useRef, useState } from 'react'
import { type CommandResult, getConnection, send } from '../lib/connection.ts'
import { errorMessage } from '../lib/errors.ts'
import { getHostToken } from '../lib/session.ts'

export interface HostGame {
  view: HostView | null
  /** local Date.now() when `view` arrived — used for clock-skew correction */
  receivedAt: number
  error: string | null
  /** true when this tab has no hostToken for the PIN, so it cannot control the room */
  unauthorized: boolean
  /** true while a host:next is on the wire: the "Далі" button is disabled meanwhile (review R8) */
  nextPending: boolean
  start: () => Promise<void>
  /** advances from the screen in `view`; a click that raced the server (stale screen) is ignored */
  next: () => Promise<void>
  kick: (playerId: string) => Promise<void>
  clearError: () => void
}

export function useHostGame(pin: string): HostGame {
  const [state, setState] = useState<{ view: HostView | null; receivedAt: number }>({
    view: null,
    receivedAt: 0,
  })
  const [error, setError] = useState<string | null>(null)
  const [unauthorized, setUnauthorized] = useState(false)
  const [nextPending, setNextPending] = useState(false)
  const nextInFlight = useRef(false)
  const pinRef = useRef(pin)
  pinRef.current = pin
  const viewRef = useRef<HostView | null>(null)
  viewRef.current = state.view

  useEffect(() => {
    const connection = getConnection()
    const onState = (view: HostView) => {
      if (view.pin !== pinRef.current) return
      setState({ view, receivedAt: Date.now() })
    }
    const resume = async () => {
      const hostToken = getHostToken(pin)
      if (!hostToken) {
        setUnauthorized(true)
        return
      }
      const res = await send('host:resume', { pin, hostToken })
      if (res.ok) {
        setError(null)
        return
      }
      if (res.error === 'NOT_AUTHORIZED' || res.error === 'ROOM_NOT_FOUND') setUnauthorized(true)
      setError(errorMessage(res.error))
    }

    const offState = connection.on('host:state', onState)
    const offOpen = connection.onOpen(() => void resume())
    if (connection.status === 'open') void resume()
    return () => {
      offState()
      offOpen()
    }
  }, [pin])

  const run = useCallback(
    async (fn: (hostToken: string) => Promise<CommandResult<'host:start'>>) => {
      const hostToken = getHostToken(pin)
      if (!hostToken) {
        setError(errorMessage('NOT_AUTHORIZED'))
        return
      }
      const res = await fn(hostToken)
      setError(res.ok ? null : errorMessage(res.error))
    },
    [pin],
  )

  const start = useCallback(
    () => run((hostToken) => send('host:start', { pin, hostToken })),
    [run, pin],
  )
  const next = useCallback(async () => {
    const view = viewRef.current
    if (nextInFlight.current || !view) return
    const expectedPhase = view.phase
    if (
      expectedPhase !== 'question' &&
      expectedPhase !== 'reveal' &&
      expectedPhase !== 'leaderboard'
    )
      return
    const hostToken = getHostToken(pin)
    if (!hostToken) {
      setError(errorMessage('NOT_AUTHORIZED'))
      return
    }
    nextInFlight.current = true
    setNextPending(true)
    try {
      const res = await send('host:next', {
        pin,
        hostToken,
        expectedPhase,
        expectedQuestionIndex: view.questionIndex,
      })
      // INVALID_STATE = the room already left this screen (auto-reveal, deadline, a double click);
      // the snapshot that moved it is on its way, so there is nothing to tell the host.
      if (res.ok || res.error === 'INVALID_STATE') setError(null)
      else setError(errorMessage(res.error))
    } finally {
      nextInFlight.current = false
      setNextPending(false)
    }
  }, [pin])
  const kick = useCallback(
    (playerId: string) => run((hostToken) => send('host:kick', { pin, hostToken, playerId })),
    [run, pin],
  )
  const clearError = useCallback(() => setError(null), [])

  return { ...state, error, unauthorized, nextPending, start, next, kick, clearError }
}
