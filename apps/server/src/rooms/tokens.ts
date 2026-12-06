import { randomBytes, randomUUID, timingSafeEqual } from 'node:crypto'

/** Secret bearer token for hosts and player sessions (server rules: 24 random bytes, base64url). */
export function generateToken(): string {
  return randomBytes(24).toString('base64url')
}

export function generateId(): string {
  return randomUUID()
}

/** Constant-time comparison of two secrets. */
export function tokensEqual(a: string, b: string): boolean {
  const left = Buffer.from(a)
  const right = Buffer.from(b)
  return left.length === right.length && timingSafeEqual(left, right)
}
