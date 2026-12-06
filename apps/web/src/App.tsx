import { Route, Routes } from 'react-router'

export function App() {
  return (
    <Routes>
      <Route path="*" element={<main className="screen">ParaQuiz</main>} />
    </Routes>
  )
}
