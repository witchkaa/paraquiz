import type { ConnectionStatus } from '../lib/connection.ts'

const LABELS: Record<Exclude<ConnectionStatus, 'open'>, string> = {
  connecting: 'Підключення до сервера…',
  reconnecting: 'Зв’язок втрачено. Перепідключаємося…',
}

/** Small banner shown while the socket is not open; renders nothing when connected. */
export function ConnectionIndicator({ status }: { status: ConnectionStatus }) {
  if (status === 'open') return null
  return (
    <p
      className={`connection-status connection-status--${status}`}
      data-testid="connection-status"
      role="status"
    >
      <span className="connection-status__dot" aria-hidden="true" />
      {LABELS[status]}
    </p>
  )
}
