import { render } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { HostFinished, HostLeaderboard, HostLobby } from '../src/host/HostScreens.tsx'
import { PlayerScreen } from '../src/player/PlayerScreen.tsx'
import { hostView, playerView } from './fixtures.ts'

// A nickname with a right-to-left override must not reorder the text around it (review R11).
const RLO = 'ab‮cd'
const players = [{ id: 'p1', nickname: RLO, score: 900, connected: true }]
const leaderboard = [{ playerId: 'p1', nickname: RLO, score: 900, rank: 1 }]

const isolated = (container: HTMLElement) =>
  [...container.querySelectorAll('bdi')].map((b) => b.textContent)

describe('nicknames are bidi-isolated (review R11)', () => {
  it('in the lobby player list', () => {
    const { container } = render(
      <HostLobby view={hostView({ players })} joinUrl="x" onStart={() => {}} onKick={() => {}} />,
    )
    expect(isolated(container)).toEqual([RLO])
  })

  it('on the leaderboard', () => {
    const view = hostView({ phase: 'leaderboard', questionIndex: 0, players, leaderboard })
    const { container } = render(<HostLeaderboard view={view} onNext={() => {}} />)
    expect(isolated(container)).toEqual([RLO])
  })

  it('on the podium and the full results', () => {
    const view = hostView({ phase: 'finished', players, leaderboard })
    const { container } = render(<HostFinished view={view} />)
    expect(isolated(container)).toEqual([RLO, RLO])
  })

  it('in the player bar and the lobby greeting', () => {
    const bar = render(
      <PlayerScreen
        view={playerView({ phase: 'leaderboard', nickname: RLO, rank: 1 })}
        receivedAt={0}
        onAnswer={() => {}}
      />,
    )
    expect(isolated(bar.container)).toContain(RLO)
    bar.unmount()
    const lobby = render(
      <PlayerScreen view={playerView({ nickname: RLO })} receivedAt={0} onAnswer={() => {}} />,
    )
    expect(isolated(lobby.container)).toEqual([RLO])
  })
})
