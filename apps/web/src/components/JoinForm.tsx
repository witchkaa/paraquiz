import { NicknameSchema, PinSchema } from '@paraquiz/shared'
import { type FormEvent, useState } from 'react'
import { useNavigate } from 'react-router'
import { errorMessage } from '../lib/errors.ts'
import { setPlayerSession } from '../lib/session.ts'
import { emitWithAck } from '../lib/socket.ts'

interface JoinFormProps {
  initialPin?: string
  notice?: string | null
}

export function JoinForm({ initialPin = '', notice = null }: JoinFormProps) {
  const navigate = useNavigate()
  const [pin, setPin] = useState(initialPin)
  const [nickname, setNickname] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  async function onSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const cleanPin = pin.trim()
    if (!PinSchema.safeParse(cleanPin).success) {
      setError('PIN — це 6 цифр.')
      return
    }
    const nick = NicknameSchema.safeParse(nickname)
    if (!nick.success) {
      setError('Нікнейм має містити від 1 до 20 символів.')
      return
    }
    setError(null)
    setBusy(true)
    const res = await emitWithAck('player:join', { pin: cleanPin, nickname: nick.data })
    setBusy(false)
    if (!res.ok) {
      setError(errorMessage(res.error))
      return
    }
    setPlayerSession(cleanPin, { sessionToken: res.sessionToken, playerId: res.playerId })
    navigate(`/play/${cleanPin}`)
  }

  return (
    <form className="join-form card" onSubmit={onSubmit} noValidate>
      {notice && (
        <p className="notice" role="status" data-testid="join-notice">
          {notice}
        </p>
      )}
      <label className="field">
        <span className="field-label">PIN гри</span>
        <input
          className="input input--pin"
          data-testid="join-pin"
          inputMode="numeric"
          autoComplete="off"
          maxLength={6}
          placeholder="123456"
          value={pin}
          onChange={(e) => setPin(e.target.value.replace(/\D/g, ''))}
        />
      </label>
      <label className="field">
        <span className="field-label">Нікнейм</span>
        <input
          className="input"
          data-testid="join-nickname"
          autoComplete="nickname"
          maxLength={20}
          placeholder="Твоє ім’я в грі"
          value={nickname}
          onChange={(e) => setNickname(e.target.value)}
        />
      </label>
      {error && (
        <p className="form-error" role="alert" data-testid="join-error">
          {error}
        </p>
      )}
      <button
        className="btn btn--primary btn--big"
        type="submit"
        data-testid="join-submit"
        disabled={busy}
      >
        {busy ? 'Підключення…' : 'Увійти'}
      </button>
    </form>
  )
}
