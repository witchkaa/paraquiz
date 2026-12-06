import { Route, Routes } from 'react-router'
import { HostGamePage } from './host/HostGamePage.tsx'
import { QuizEditorPage } from './host/QuizEditorPage.tsx'
import { QuizListPage } from './host/QuizListPage.tsx'
import { JoinPage, LandingPage } from './player/JoinPage.tsx'
import { PlayerGamePage } from './player/PlayerGamePage.tsx'

export function App() {
  return (
    <Routes>
      <Route path="/" element={<LandingPage />} />
      <Route path="/play" element={<JoinPage />} />
      <Route path="/play/:pin" element={<PlayerGamePage />} />
      <Route path="/host" element={<QuizListPage />} />
      <Route path="/host/new" element={<QuizEditorPage />} />
      <Route path="/host/game/:pin" element={<HostGamePage />} />
      <Route path="*" element={<LandingPage />} />
    </Routes>
  )
}
