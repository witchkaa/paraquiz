import { type FormEvent, type ReactNode, useCallback, useState } from 'react'
import { clearHostAccessKey, getHostAccessKey, setHostAccessKey } from '../lib/session.ts'

/**
 * Optional host key (review R1, ADR-0017). A server started with HOST_KEY answers host:create and
 * POST /api/quizzes with NOT_AUTHORIZED / 401 until the teacher proves they know the key. The key is asked
 * once, kept in sessionStorage and sent with every later request. Without HOST_KEY the form never appears.
 */
export interface HostKeyPrompt {
  /**
   * Runs `request` with the stored key (or none). While it answers "unauthorized", asks for the key
   * and retries. Resolves `null` when the teacher cancels the form.
   */
  withHostKey: <T>(
    request: (hostKey: string | undefined) => Promise<T>,
    isUnauthorized: (result: T) => boolean,
  ) => Promise<T | null>
  /** the form, or null while nothing is being asked */
  form: ReactNode
}

interface Pending {
  /** a key was sent and the server rejected it */
  rejected: boolean
  resolve: (key: string | null) => void
}

export function useHostKeyPrompt(): HostKeyPrompt {
  const [pending, setPending] = useState<Pending | null>(null)

  const ask = useCallback(
    (rejected: boolean) =>
      new Promise<string | null>((resolve) => {
        setPending({ rejected, resolve })
      }),
    [],
  )

  const withHostKey = useCallback(
    async <T,>(
      request: (hostKey: string | undefined) => Promise<T>,
      isUnauthorized: (result: T) => boolean,
    ): Promise<T | null> => {
      for (;;) {
        const sent = getHostAccessKey() ?? undefined
        const result = await request(sent)
        if (!isUnauthorized(result)) return result
        clearHostAccessKey()
        const entered = await ask(sent !== undefined)
        if (entered === null) return null
        setHostAccessKey(entered)
      }
    },
    [ask],
  )

  const finish = (key: string | null) => {
    pending?.resolve(key)
    setPending(null)
  }

  const form = pending ? (
    <HostKeyForm rejected={pending.rejected} onSubmit={finish} onCancel={() => finish(null)} />
  ) : null

  return { withHostKey, form }
}

interface HostKeyFormProps {
  rejected: boolean
  onSubmit: (key: string) => void
  onCancel: () => void
}

export function HostKeyForm({ rejected, onSubmit, onCancel }: HostKeyFormProps) {
  const [key, setKey] = useState('')
  const submit = (e: FormEvent) => {
    e.preventDefault()
    const trimmed = key.trim()
    if (trimmed) onSubmit(trimmed)
  }
  return (
    <form className="card host-key-form" onSubmit={submit} data-testid="host-key-form">
      <h2>Ключ ведучого</h2>
      <p className="muted">
        Цей сервер дозволяє створювати ігри й квізи лише з ключем ведучого. Ключ дає адміністратор
        сервера; його запитаємо один раз для цієї вкладки.
      </p>
      <label className="field">
        <span className="field-label">Ключ</span>
        <input
          className="input"
          type="password"
          autoComplete="off"
          data-testid="host-key-input"
          value={key}
          onChange={(e) => setKey(e.target.value)}
        />
      </label>
      {rejected && (
        <p className="form-error" role="alert" data-testid="host-key-error">
          Ключ не підійшов. Перевір його й спробуй ще раз.
        </p>
      )}
      <div className="row row--end">
        <button type="button" className="btn btn--ghost" onClick={onCancel}>
          Скасувати
        </button>
        <button
          type="submit"
          className="btn btn--primary"
          data-testid="host-key-submit"
          disabled={key.trim() === ''}
        >
          Продовжити
        </button>
      </div>
    </form>
  )
}
