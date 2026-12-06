import { useEffect, useState } from 'react'
import { remainingMs, remainingSeconds } from '../lib/clock.ts'

interface CountdownProps {
  endsAt: number
  serverNow: number
  receivedAt: number
  className?: string
}

/** Renders the seconds left of the current round, corrected for client/server clock skew. */
export function Countdown({ endsAt, serverNow, receivedAt, className }: CountdownProps) {
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 250)
    return () => window.clearInterval(id)
  }, [])

  const seconds = remainingSeconds(remainingMs(endsAt, serverNow, receivedAt, now))
  return (
    <div
      className={`countdown${seconds <= 5 ? ' countdown--urgent' : ''}${className ? ` ${className}` : ''}`}
      data-testid="countdown"
      role="timer"
      aria-label={`Залишилось ${seconds} с`}
    >
      {seconds}
    </div>
  )
}
