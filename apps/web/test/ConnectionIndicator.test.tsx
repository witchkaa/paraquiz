import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { ConnectionIndicator } from '../src/components/ConnectionIndicator.tsx'

describe('ConnectionIndicator', () => {
  it('is hidden while the connection is open', () => {
    render(<ConnectionIndicator status="open" />)
    expect(screen.queryByTestId('connection-status')).toBeNull()
  })

  it('tells the user when the connection is being (re)established', () => {
    const { rerender } = render(<ConnectionIndicator status="connecting" />)
    expect(screen.getByTestId('connection-status').textContent).toContain('Підключення')
    rerender(<ConnectionIndicator status="reconnecting" />)
    expect(screen.getByTestId('connection-status').textContent).toContain('Перепідключаємося')
  })
})
