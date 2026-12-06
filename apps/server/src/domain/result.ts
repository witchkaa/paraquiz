import type { ErrorCode } from '@paraquiz/shared'

export type Result<T = undefined> = { ok: true; value: T } | { ok: false; error: ErrorCode }

export function ok(): Result
export function ok<T>(value: T): Result<T>
export function ok<T>(value?: T): Result<T | undefined> {
  return { ok: true, value }
}

export function err(error: ErrorCode): { ok: false; error: ErrorCode } {
  return { ok: false, error }
}
