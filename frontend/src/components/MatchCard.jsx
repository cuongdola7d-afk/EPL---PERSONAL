import { clubVisual } from '../utils/matchView.js'
import { resolveMatchDisplay } from '../utils/liveScores.js'
import { matchStatusMeta } from '../utils/matchStatus.js'
import MatchKickoff from './MatchKickoff.jsx'
import { useLiveClock } from '../hooks/useLiveClock.js'

export { matchStatusMeta }

export function ClubCrest({ name, large = false }) {
  const { color, code } = clubVisual(name)
  return <span className={`mx-crest${large ? ' mx-crest-large' : ''}`} style={{ '--mx-club-color': color }} aria-hidden="true">{code}</span>
}

export function MatchStatus({ status, liveState = null, detail = false }) {
  const nowMs = useLiveClock(liveState)
  const { tone, label, isLive } = matchStatusMeta(status, liveState, nowMs, { detail })
  return (
    <span className={`mx-status mx-status-${tone}`}>
      {isLive && <span className="mx-live-dot" aria-hidden="true" />}
      {label}
    </span>
  )
}

function MatchCard({ match, season, onOpen, liveState = null, isFlashing = false }) {
  const display = resolveMatchDisplay(match, liveState)
  const { scored, homeGoals, awayGoals } = display
  const homeWon = scored && homeGoals > awayGoals
  const awayWon = scored && awayGoals > homeGoals
  const { tone, label: statusText } = matchStatusMeta(match.status, liveState)
  const statusAria = scored ? `${statusText}, ${homeGoals}–${awayGoals}` : statusText

  return (
    <button
      className={`mx-match-card mx-card-${tone}`}
      type="button"
      onClick={() => onOpen(match.id)}
      aria-label={`${match.homeClub} gặp ${match.awayClub}, ${statusAria}`}
    >
      <span className={`mx-match-meta${season === 2026 ? ' mx-match-meta-timed' : ''}`}>
        <MatchStatus status={match.status} liveState={liveState} />
        {season === 2026 && <MatchKickoff match={match} season={season} variant="card" />}
        {season === 2026 && <span className="mx-tz">Giờ Việt Nam</span>}
      </span>
      <span className="mx-match-main">
        <span className={`mx-team mx-team-home${awayWon ? ' mx-team-lost' : ''}${homeWon ? ' mx-team-won' : ''}`}>
          <span className="mx-team-name">{match.homeClub}</span>
          <ClubCrest name={match.homeClub} />
        </span>
        <span className={`mx-card-score${!scored ? ' mx-score-vs' : ''}${isFlashing ? ' mx-score-flash' : ''}`} aria-live="polite">
          <strong>{scored ? `${homeGoals} – ${awayGoals}` : 'vs'}</strong>
        </span>
        <span className={`mx-team mx-team-away${homeWon ? ' mx-team-lost' : ''}${awayWon ? ' mx-team-won' : ''}`}>
          <ClubCrest name={match.awayClub} />
          <span className="mx-team-name">{match.awayClub}</span>
        </span>
      </span>
    </button>
  )
}

export default MatchCard
