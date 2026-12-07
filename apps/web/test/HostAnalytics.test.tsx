import { fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { HostAnalytics } from '../src/host/HostAnalytics.tsx'
import { HostFinished } from '../src/host/HostScreens.tsx'
import { gameAnalytics, hostView, questionAnalytics } from './fixtures.ts'

describe('HostAnalytics', () => {
  it('renders one row per question with formatted statistics', () => {
    render(
      <HostAnalytics
        analytics={gameAnalytics({
          questions: [
            questionAnalytics(),
            questionAnalytics({
              questionIndex: 1,
              text: 'Без відповідей',
              difficulty: null,
              discrimination: null,
              pointBiserial: null,
              meanCorrectTimeMs: null,
            }),
          ],
        })}
        onExportCsv={() => {}}
      />,
    )
    const cells = (i: number) =>
      within(screen.getByTestId(`analytics-row-${i}`))
        .getAllByRole('cell')
        .map((c) => c.textContent)
    expect(cells(0).slice(2, 7)).toEqual(['75 %', '0,40', '0,35', '12', '3,2 с'])
    expect(cells(1).slice(2, 5)).toEqual(['—', '—', '—'])
    expect(screen.getByTestId('kr20').textContent).toBe('0,74')
    expect(screen.getByTestId('analytics-summary').textContent).toContain(
      'квіз узгоджено вимірює знання',
    )
  })

  it('shows flag badges with Ukrainian labels and an explanation tooltip', () => {
    render(
      <HostAnalytics
        analytics={gameAnalytics({
          questions: [
            questionAnalytics({ flags: ['NEGATIVE_DISCRIMINATION', 'STRONG_DISTRACTOR'] }),
          ],
        })}
        onExportCsv={() => {}}
      />,
    )
    const row = screen.getByTestId('analytics-row-0')
    const badge = within(row).getByTestId('flag-NEGATIVE_DISCRIMINATION')
    expect(badge.textContent).toBe('Перевірте ключ')
    expect(badge.getAttribute('title')).toContain('D < 0')
    expect(within(row).getByTestId('flag-STRONG_DISTRACTOR').textContent).toBe('Сильний дистрактор')
    expect(screen.getByTestId('flag-legend').textContent).toContain('Занадто легке')
  })

  it('warns about a small sample only when reliableSample is false', () => {
    const { rerender } = render(
      <HostAnalytics analytics={gameAnalytics()} onExportCsv={() => {}} />,
    )
    expect(screen.queryByTestId('analytics-warning')).toBeNull()
    rerender(
      <HostAnalytics
        analytics={gameAnalytics({ participants: 6, reliableSample: false })}
        onExportCsv={() => {}}
      />,
    )
    expect(screen.getByTestId('analytics-warning').textContent).toContain('менше 10 учасників')
  })

  it('expands a row into the upper/lower group distribution with the correct choice marked', () => {
    render(<HostAnalytics analytics={gameAnalytics()} onExportCsv={() => {}} />)
    expect(screen.queryByTestId('analytics-detail-0')).toBeNull()
    const toggle = screen.getByTestId('analytics-toggle-0')
    fireEvent.click(toggle)
    expect(toggle.getAttribute('aria-expanded')).toBe('true')
    const detail = screen.getByTestId('analytics-detail-0')
    const choices = detail.querySelectorAll('.distribution__choice')
    expect(choices).toHaveLength(4)
    expect(choices[1]?.classList.contains('distribution__choice--correct')).toBe(true)
    expect(choices[1]?.textContent).toContain('правильна відповідь')
    fireEvent.click(toggle)
    expect(screen.queryByTestId('analytics-detail-0')).toBeNull()
  })

  it('calls onExportCsv from the download button', () => {
    const onExport = vi.fn()
    render(<HostAnalytics analytics={gameAnalytics()} onExportCsv={onExport} />)
    fireEvent.click(screen.getByTestId('export-csv'))
    expect(onExport).toHaveBeenCalledTimes(1)
  })
})

describe('HostFinished tabs', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  const finished = hostView({
    phase: 'finished',
    leaderboard: [{ playerId: 'p1', nickname: 'Оля', score: 2000, rank: 1 }],
    analytics: gameAnalytics(),
  })

  it('shows the podium first and switches to the analytics tab', () => {
    render(<HostFinished view={finished} />)
    expect(screen.getByTestId('podium')).toBeTruthy()
    expect(screen.queryByTestId('analytics-table')).toBeNull()
    fireEvent.click(screen.getByTestId('tab-analytics'))
    expect(screen.getByTestId('analytics-table')).toBeTruthy()
    expect(screen.queryByTestId('podium')).toBeNull()
    expect(screen.getByTestId('tab-analytics').getAttribute('aria-selected')).toBe('true')
  })

  it('downloads the CSV as a Blob', async () => {
    const createObjectURL = vi.fn((_blob: Blob) => 'blob:analytics')
    const revokeObjectURL = vi.fn()
    Object.assign(URL, { createObjectURL, revokeObjectURL })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    render(<HostFinished view={finished} />)
    fireEvent.click(screen.getByTestId('tab-analytics'))
    fireEvent.click(screen.getByTestId('export-csv'))

    expect(click).toHaveBeenCalledTimes(1)
    const blob = createObjectURL.mock.calls[0]?.[0]
    expect(blob?.type).toBe('text/csv;charset=utf-8')
    const bytes = new Uint8Array(await (blob as Blob).arrayBuffer())
    expect([...bytes.slice(0, 3)]).toEqual([0xef, 0xbb, 0xbf])
  })

  it('explains when analytics are not available', () => {
    render(<HostFinished view={{ ...finished, analytics: null }} />)
    fireEvent.click(screen.getByTestId('tab-analytics'))
    expect(screen.getByTestId('analytics-empty')).toBeTruthy()
  })
})
