import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { HostLobby } from '../src/host/HostScreens.tsx'
import { hostView } from './fixtures.ts'

const joinUrl = 'http://localhost:5173/play?pin=123456'

describe('HostLobby', () => {
  it('shows the PIN and disables start with 0 players', () => {
    const onStart = vi.fn()
    render(<HostLobby view={hostView()} joinUrl={joinUrl} onStart={onStart} onKick={() => {}} />)
    expect(screen.getByTestId('pin').textContent).toBe('123456')
    const start = screen.getByTestId('start-game') as HTMLButtonElement
    expect(start.disabled).toBe(true)
    fireEvent.click(start)
    expect(onStart).not.toHaveBeenCalled()
  })

  it('enables start and lists players with kick buttons', () => {
    const onStart = vi.fn()
    const onKick = vi.fn()
    const view = hostView({
      players: [{ id: 'p1', nickname: 'Оля', score: 0, connected: true }],
    })
    render(<HostLobby view={view} joinUrl={joinUrl} onStart={onStart} onKick={onKick} />)
    const start = screen.getByTestId('start-game') as HTMLButtonElement
    expect(start.disabled).toBe(false)
    fireEvent.click(start)
    expect(onStart).toHaveBeenCalledTimes(1)

    expect(screen.getByTestId('player-list').textContent).toContain('Оля')
    fireEvent.click(screen.getByTestId('kick-Оля'))
    expect(onKick).toHaveBeenCalledWith('p1')
  })

  it('renders a QR code for the join URL', () => {
    const { container } = render(
      <HostLobby view={hostView()} joinUrl={joinUrl} onStart={() => {}} onKick={() => {}} />,
    )
    expect(container.querySelector('.qr svg')).not.toBeNull()
  })
})
