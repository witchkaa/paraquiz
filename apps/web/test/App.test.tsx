import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import { App } from '../src/App.tsx'

function renderAt(url: string) {
  render(
    <MemoryRouter initialEntries={[url]}>
      <App />
    </MemoryRouter>,
  )
}

describe('App routes', () => {
  it('landing shows the join form and a link for teachers', () => {
    renderAt('/')
    expect(screen.getByText('Приєднатися до гри')).toBeTruthy()
    expect(screen.getByTestId('join-pin')).toBeTruthy()
    expect(screen.getByTestId('join-nickname')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Я викладач' }).getAttribute('href')).toBe('/host')
  })

  it('/play prefills the PIN from the QR code query', () => {
    renderAt('/play?pin=654321')
    expect((screen.getByTestId('join-pin') as HTMLInputElement).value).toBe('654321')
  })
})
