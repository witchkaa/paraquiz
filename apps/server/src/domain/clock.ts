/** Source of server time (ADR-0005). Inject a fake in tests; never call Date.now() in the domain. */
export interface Clock {
  now(): number
}

export const systemClock: Clock = { now: () => Date.now() }
