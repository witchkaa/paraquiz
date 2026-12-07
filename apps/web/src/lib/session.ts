/**
 * Tokens are kept in sessionStorage keyed by PIN so a reload resumes the game (FR-16, FR-17).
 * Every access is guarded: storage can be unavailable (private mode, blocked site data).
 */

export interface PlayerSession {
  sessionToken: string
  playerId: string
}

const hostKey = (pin: string) => `paraquiz:host:${pin}`
const playerKey = (pin: string) => `paraquiz:player:${pin}`
/** The server's HOST_KEY as typed by the teacher (ADR-0017): asked once, kept for this tab only. */
const HOST_ACCESS_KEY = 'paraquiz:host-key'

function read(key: string): string | null {
  try {
    return window.sessionStorage.getItem(key)
  } catch {
    return null
  }
}

function write(key: string, value: string): void {
  try {
    window.sessionStorage.setItem(key, value)
  } catch {
    // storage unavailable: the game still works, only reload-resume is lost
  }
}

function remove(key: string): void {
  try {
    window.sessionStorage.removeItem(key)
  } catch {
    // ignore
  }
}

export function getHostToken(pin: string): string | null {
  return read(hostKey(pin))
}

export function setHostToken(pin: string, hostToken: string): void {
  write(hostKey(pin), hostToken)
}

export function clearHostToken(pin: string): void {
  remove(hostKey(pin))
}

export function getHostAccessKey(): string | null {
  return read(HOST_ACCESS_KEY)
}

export function setHostAccessKey(key: string): void {
  write(HOST_ACCESS_KEY, key)
}

export function clearHostAccessKey(): void {
  remove(HOST_ACCESS_KEY)
}

export function getPlayerSession(pin: string): PlayerSession | null {
  const raw = read(playerKey(pin))
  if (!raw) return null
  try {
    const parsed: unknown = JSON.parse(raw)
    if (
      typeof parsed === 'object' &&
      parsed !== null &&
      'sessionToken' in parsed &&
      'playerId' in parsed &&
      typeof parsed.sessionToken === 'string' &&
      typeof parsed.playerId === 'string'
    ) {
      return { sessionToken: parsed.sessionToken, playerId: parsed.playerId }
    }
  } catch {
    // corrupted entry: treat as missing
  }
  return null
}

export function setPlayerSession(pin: string, session: PlayerSession): void {
  write(playerKey(pin), JSON.stringify(session))
}

export function clearPlayerSession(pin: string): void {
  remove(playerKey(pin))
}
