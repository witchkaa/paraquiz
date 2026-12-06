import { useSyncExternalStore } from 'react'
import { type ConnectionStatus, getConnection } from './connection.ts'

function subscribe(onChange: () => void): () => void {
  return getConnection().onStatus(onChange)
}

function snapshot(): ConnectionStatus {
  return getConnection().status
}

/** Live status of the tab's WebSocket. Opens the connection on first use. */
export function useConnectionStatus(): ConnectionStatus {
  return useSyncExternalStore(subscribe, snapshot, snapshot)
}
