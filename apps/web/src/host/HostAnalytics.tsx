import type { GameAnalytics, QuestionAnalytics, QuestionFlag } from '@paraquiz/shared'
import { Fragment, useState } from 'react'
import { answerStyle } from '../components/answers.ts'
import {
  choiceLetter,
  FLAG_INFO,
  FLAG_ORDER,
  formatDecimal,
  formatMs,
  formatPercent,
  kr20Interpretation,
} from './analyticsFormat.ts'

interface HostAnalyticsProps {
  analytics: GameAnalytics
  /** called by the "download CSV" button */
  onExportCsv: () => void
}

/** Item analysis of a finished game (ADR-0013, FR-18/FR-19). Pure rendering of `HostView.analytics`. */
export function HostAnalytics({ analytics, onExportCsv }: HostAnalyticsProps) {
  const [expanded, setExpanded] = useState<ReadonlySet<number>>(new Set())

  const toggle = (index: number) =>
    setExpanded((prev) => {
      const next = new Set(prev)
      if (next.has(index)) next.delete(index)
      else next.add(index)
      return next
    })

  return (
    <section className="analytics" data-testid="analytics">
      {!analytics.reliableSample && (
        <p className="analytics-warning" role="note" data-testid="analytics-warning">
          <strong>Мала вибірка.</strong> У грі менше 10 учасників ({analytics.participants}), тому
          показники нижче дуже шумні: одна випадкова відповідь помітно змінює складність і
          дискримінацію. Використовуйте їх як підказку, а не як висновок.
        </p>
      )}

      <div className="analytics-summary" data-testid="analytics-summary">
        <div className="stat card">
          <span className="stat__label">Учасників</span>
          <span className="stat__value">{analytics.participants}</span>
        </div>
        <div className="stat card">
          <span className="stat__label">Середня частка правильних</span>
          <span className="stat__value">{formatPercent(analytics.meanCorrectRate)}</span>
        </div>
        <div className="stat card stat--wide">
          <span className="stat__label">Надійність KR-20</span>
          <span className="stat__value" data-testid="kr20">
            {formatDecimal(analytics.kr20)}
          </span>
          <span className="stat__hint">{kr20Interpretation(analytics.kr20)}</span>
        </div>
      </div>

      <div className="row row--between">
        <h2>Аналітика питань</h2>
        <button
          type="button"
          className="btn btn--secondary"
          data-testid="export-csv"
          onClick={onExportCsv}
        >
          Завантажити CSV
        </button>
      </div>

      <div className="analytics-scroll">
        <table className="analytics-table" data-testid="analytics-table">
          <thead>
            <tr>
              <th scope="col">#</th>
              <th scope="col">Питання</th>
              <th scope="col" title="Частка всіх учасників, які відповіли правильно">
                Складність
              </th>
              <th scope="col" title="Дискримінація: p(верхні 27 %) − p(нижні 27 %)">
                D
              </th>
              <th scope="col" title="Точково-бісеріальна кореляція з сумою без цього питання">
                r
              </th>
              <th scope="col">Відповідей</th>
              <th scope="col" title="Середній час правильної відповіді">
                Час
              </th>
              <th scope="col">Прапорці</th>
            </tr>
          </thead>
          <tbody>
            {analytics.questions.map((q) => (
              <Fragment key={q.questionIndex}>
                <QuestionRow
                  question={q}
                  expanded={expanded.has(q.questionIndex)}
                  onToggle={() => toggle(q.questionIndex)}
                />
                {expanded.has(q.questionIndex) && <DistributionRow question={q} />}
              </Fragment>
            ))}
          </tbody>
        </table>
      </div>

      <FlagLegend />
    </section>
  )
}

function QuestionRow({
  question: q,
  expanded,
  onToggle,
}: {
  question: QuestionAnalytics
  expanded: boolean
  onToggle: () => void
}) {
  const detailId = `analytics-detail-${q.questionIndex}`
  return (
    <tr className="analytics-row" data-testid={`analytics-row-${q.questionIndex}`}>
      <td>{q.questionIndex + 1}</td>
      <td className="analytics-row__text">
        <button
          type="button"
          className="link-button"
          aria-expanded={expanded}
          aria-controls={detailId}
          data-testid={`analytics-toggle-${q.questionIndex}`}
          onClick={onToggle}
        >
          <span aria-hidden="true">{expanded ? '▾' : '▸'}</span> {q.text}
        </button>
      </td>
      <td>{formatPercent(q.difficulty)}</td>
      <td>{formatDecimal(q.discrimination)}</td>
      <td>{formatDecimal(q.pointBiserial)}</td>
      <td>{q.responses}</td>
      <td>{formatMs(q.meanCorrectTimeMs)}</td>
      <td>
        <span className="flag-list">
          {q.flags.map((f) => (
            <FlagBadge key={f} flag={f} />
          ))}
        </span>
      </td>
    </tr>
  )
}

function FlagBadge({ flag }: { flag: QuestionFlag }) {
  const info = FLAG_INFO[flag]
  return (
    <span
      className={`flag flag--${flag.toLowerCase()}`}
      title={info.description}
      data-testid={`flag-${flag}`}
    >
      {info.label}
    </span>
  )
}

function DistributionRow({ question: q }: { question: QuestionAnalytics }) {
  const upperTotal = Math.max(
    1,
    q.upperChoiceCounts.reduce((a, b) => a + b, 0),
  )
  const lowerTotal = Math.max(
    1,
    q.lowerChoiceCounts.reduce((a, b) => a + b, 0),
  )
  const choices = Math.max(q.choiceCounts.length, q.upperChoiceCounts.length)
  return (
    <tr className="analytics-detail" id={`analytics-detail-${q.questionIndex}`}>
      <td colSpan={8} data-testid={`analytics-detail-${q.questionIndex}`}>
        <p className="muted">
          Розподіл відповідей у верхній і нижній групах (27 % за кількістю правильних відповідей
          {q.groupSize !== null ? `, по ${q.groupSize} учасн.` : ''})
        </p>
        <ul className="distribution">
          {Array.from({ length: choices }, (_, i) => {
            const style = answerStyle(i)
            const correct = i === q.correctIndex
            const upper = q.upperChoiceCounts[i] ?? 0
            const lower = q.lowerChoiceCounts[i] ?? 0
            return (
              <li
                // biome-ignore lint/suspicious/noArrayIndexKey: choices are positional
                key={i}
                className={`distribution__choice${correct ? ' distribution__choice--correct' : ''}`}
              >
                <span className="distribution__label">
                  <span aria-hidden="true">{style.shape}</span> {choiceLetter(i)}
                  {q.choices[i] ? (
                    <span className="distribution__text"> {q.choices[i]}</span>
                  ) : null}
                  {correct && (
                    <span className="tile-check">
                      {' '}
                      <span aria-hidden="true">✔</span>
                      <span className="sr-only">правильна відповідь</span>
                    </span>
                  )}
                </span>
                <DistributionBar
                  group="Верхня"
                  count={upper}
                  share={upper / upperTotal}
                  color={style.color}
                />
                <DistributionBar
                  group="Нижня"
                  count={lower}
                  share={lower / lowerTotal}
                  color={style.color}
                />
              </li>
            )
          })}
        </ul>
      </td>
    </tr>
  )
}

function DistributionBar({
  group,
  count,
  share,
  color,
}: {
  group: string
  count: number
  share: number
  color: string
}) {
  return (
    <span className="distribution__bar-row">
      <span className="distribution__group">{group}</span>
      <span className="distribution__track">
        <span
          className={`distribution__bar answer--${color}`}
          style={{ width: `${Math.round(share * 100)}%` }}
        />
      </span>
      <span className="distribution__count">{count}</span>
    </span>
  )
}

function FlagLegend() {
  return (
    <dl className="flag-legend" data-testid="flag-legend">
      {FLAG_ORDER.map((flag) => (
        <div key={flag} className="flag-legend__item">
          <dt>
            <span className={`flag flag--${flag.toLowerCase()}`}>{FLAG_INFO[flag].label}</span>
          </dt>
          <dd className="muted">{FLAG_INFO[flag].description}</dd>
        </div>
      ))}
    </dl>
  )
}
