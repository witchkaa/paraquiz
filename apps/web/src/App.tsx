import { Route, Routes } from 'react-router'
import { HostGamePage } from './host/HostGamePage.tsx'
import { QuizListPage } from './host/QuizListPage.tsx'

export function App() {
  return (
    <Routes>
      <Route path="/host" element={<QuizListPage />} />
      <Route path="/host/game/:pin" element={<HostGamePage />} />
      <Route path="*" element={<main className="screen">ParaQuiz</main>} />
    </Routes>
  )
}
