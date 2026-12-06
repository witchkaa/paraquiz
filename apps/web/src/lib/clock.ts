/**
 * Countdown helpers (ADR-0005). The server sends `endsAt` and `serverNow` in server time;
 * `receivedAt` is the local `Date.now()` when the view arrived.
 * skew = serverNow - receivedAt, so the current server time is approximately `now + skew`.
 */
export function remainingMs(
  endsAt: number,
  serverNow: number,
  receivedAt: number,
  now: number,
): number {
  const skew = serverNow - receivedAt
  return Math.max(0, endsAt - (now + skew))
}

/** Whole seconds to show on the timer: rounds up so "1" is visible until the very end. */
export function remainingSeconds(ms: number): number {
  return Math.ceil(Math.max(0, ms) / 1000)
}
