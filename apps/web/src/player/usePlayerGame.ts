import type { PlayerView } from '@paraquiz/shared'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { getConnection, send } from '../lib/connection.ts'
import { errorMessage, REMOVED_MESSAGES } from '../lib/errors.ts'
import { clearPlayerSession, getPlayerSession } from '../lib/session.ts'

export interface PlayerGame {
  view: PlayerView | null
  /** local Date.now() when `view` arrived — used for clock-skew correction */
  receivedAt: number
  error: string | null
  /** questionIndex of an answer sent from this tab, shown before the server snapshot confirms it */
  sentFor: number | null
  answer: (choiceIndex: number) => Promise<void>
}

/** Where a removed player is sent: the join page, with a message in router state. */
export interface JoinPageState {
  message?: string
}

export function usePlayerGame(pin: string): PlayerGame {
  const navigate = useNavigate()
  const [state, setState] = useState<{ view: PlayerView | null; receivedAt: number }>({
    view: null,
    receivedAt: 0,
  })
  const [error, setError] = useState<string | null>(null)
  const [sentFor, setSentFor] = useState<number | null>(null)
  const viewRef = useRef<PlayerView | null>(null)
  viewRef.current = state.view

  useEffect(() => {
    const connection = getConnection()
    const leave = (message: string, keepPin: boolean) => {
      clearPlayerSession(pin)
      const target = keepPin ? `/play?pin=${pin}` : '/play'
      const routerState: JoinPageState = { message }
      navigate(target, { replace: true, state: routerState })
    }
    const onState = (view: PlayerView) => {
      if (view.pin !== pin) return
      setState({ view, receivedAt: Date.now() })
    }
    const onRemoved = ({ reason }: { reason: 'KICKED' | 'ROOM_CLOSED' }) => {
      leave(REMOVED_MESSAGES[reason], false)
    }
    const resume = async () => {
      const session = getPlayerSession(pin)
      if (!session) {
        navigate(`/play?pin=${pin}`, { replace: true })
        return
      }
      const res = await send('player:rejoin', { pin, sessionToken: session.sessionToken })
      if (res.ok) {
        setError(null)
        return
      }
      if (res.error === 'NETWORK') {
        setError(errorMessage(res.error))
        return
      }
      leave(errorMessage(res.error), res.error !== 'ROOM_NOT_FOUND')
    }

    const offState = connection.on('player:state', onState)
    const offRemoved = connection.on('player:removed', onRemoved)
    const offOpen = connection.onOpen(() => void resume())
    if (connection.status === 'open') void resume()
    return () => {
      offState()
      offRemoved()
      offOpen()
    }
  }, [pin, navigate])

  const answer = useCallback(
    async (choiceIndex: number) => {
      const view = viewRef.current
      if (view?.phase !== 'question') return
      const questionIndex = view.questionIndex
      setSentFor(questionIndex)
      setError(null)
      const payload = { pin, questionIndex, choiceIndex }
      let res = await send('player:answer', payload)
      // Failover (NFR-9): a tap that hits a dying server instance resolves NETWORK. Retry once: the connection
      // queues it until the socket is back and player:rejoin has run (onOpen hooks go first). Safe because the
      // server answers a duplicate with ALREADY_ANSWERED. Found by e2e/failover.spec.ts.
      if (!res.ok && res.error === 'NETWORK') res = await send('player:answer', payload)
      if (res.ok || res.error === 'ALREADY_ANSWERED') return
      setSentFor(null)
      setError(errorMessage(res.error))
    },
    [pin],
  )

  return { ...state, error, sentFor, answer }
}
