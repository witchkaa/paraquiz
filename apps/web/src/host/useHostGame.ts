import type { HostView } from '@paraquiz/shared'
import { useCallback, useEffect, useRef, useState } from 'react'
import { errorMessage } from '../lib/errors.ts'
import { getHostToken } from '../lib/session.ts'
import { type AckResult, emitWithAck, getSocket } from '../lib/socket.ts'

export interface HostGame {
  view: HostView | null
  /** local Date.now() when `view` arrived — used for clock-skew correction */
  receivedAt: number
  error: string | null
  /** true when this tab has no hostToken for the PIN, so it cannot control the room */
  unauthorized: boolean
  start: () => Promise<void>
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
  const pinRef = useRef(pin)
  pinRef.current = pin

  useEffect(() => {
    const socket = getSocket()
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
      const res = await emitWithAck('host:resume', { pin, hostToken })
      if (!res.ok) {
        if (res.error === 'NOT_AUTHORIZED' || res.error === 'ROOM_NOT_FOUND') setUnauthorized(true)
        setError(errorMessage(res.error))
      }
    }

    socket.on('host:state', onState)
    socket.on('connect', resume)
    if (socket.connected) void resume()
    return () => {
      socket.off('host:state', onState)
      socket.off('connect', resume)
    }
  }, [pin])

  const run = useCallback(
    async (fn: (hostToken: string) => Promise<AckResult<'host:start'>>) => {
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
    () => run((hostToken) => emitWithAck('host:start', { pin, hostToken })),
    [run, pin],
  )
  const next = useCallback(
    () => run((hostToken) => emitWithAck('host:next', { pin, hostToken })),
    [run, pin],
  )
  const kick = useCallback(
    (playerId: string) =>
      run((hostToken) => emitWithAck('host:kick', { pin, hostToken, playerId })),
    [run, pin],
  )
  const clearError = useCallback(() => setError(null), [])

  return { ...state, error, unauthorized, start, next, kick, clearError }
}
