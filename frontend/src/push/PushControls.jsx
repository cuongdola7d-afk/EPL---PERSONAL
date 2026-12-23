import { useEffect, useRef, useState } from 'react'
import { usePush } from './PushProvider.jsx'
import { headerCount, matchBellEligible } from '../utils/push.js'
import { clubOn, matchOn } from './display.js'
import { clubShortName } from '../utils/clubView.js'
import './Push.css'

export function BellIcon() {
  return <svg className="push-icon" viewBox="0 0 24 24" aria-hidden="true">
    <path d="M6 9a6 6 0 0 1 12 0c0 6 2.5 7 2.5 7h-17S6 15 6 9M10 20a2.2 2.2 0 0 0 4 0" />
  </svg>
}

/** Swing, pop and ring wave when turned on; a short swing when turned off. Only ever started by a click. */
function useBellMotion() {
  const [motion, setMotion] = useState('')
  const timer = useRef(0)
  const frame = useRef(0)
  useEffect(() => () => { clearTimeout(timer.current); cancelAnimationFrame(frame.current) }, [])
  const play = on => {
    setMotion('')
    cancelAnimationFrame(frame.current)
    frame.current = requestAnimationFrame(() => setMotion(on ? ' is-ring' : ' is-off'))
    clearTimeout(timer.current)
    timer.current = setTimeout(() => setMotion(''), 1000)
  }
  return [motion, play]
}

export function ClubFollowButton({ clubId, clubName, season }) {
  const push = usePush()
  const [motion, play] = useBellMotion()
  if (!push.available || season !== 2026) return null
  const on = clubOn(push, clubId)
  const busy = `club:${clubId}` in push.pending
  const name = clubShortName(clubName)
  return <button type="button" className={`push-follow${on ? ' is-on' : ''}${motion}`} aria-pressed={on} aria-busy={busy}
    aria-label={on ? `Đang theo dõi ${name}` : `Theo dõi ${name}`}
    onClick={event => {
      if (busy) return
      if (on) push.askUnfollow({ id: clubId, name }, event.currentTarget)
      else if (push.follow(clubId, event.currentTarget)) play(true)
    }}>
    <BellIcon />{on ? 'Đang theo dõi' : 'Theo dõi'}
  </button>
}

export function MatchBell({ match, season, className = '' }) {
  const push = usePush()
  const [motion, play] = useBellMotion()
  if (!push.available || !matchBellEligible(match, season)) return null
  const on = matchOn(push, match)
  const busy = `match:${match.id}` in push.pending
  const title = `${clubShortName(match.homeClub)} – ${clubShortName(match.awayClub)}`
  return <button type="button" className={`push-match-bell ${className}${motion}`} aria-pressed={on} aria-busy={busy}
    aria-label={`Thông báo trận ${title}`}
    onClick={event => {
      event.stopPropagation()
      if (busy) return
      if (push.setMatch(match, !on, event.currentTarget)) play(!on)
    }}>
    <BellIcon />
  </button>
}

/** Match list: the card stays a <button>, so the bell sits next to it, never inside it. */
export function MatchCardSlot({ match, season, children }) {
  const push = usePush()
  const shown = push.available && matchBellEligible(match, season)
  return <div className={`push-card-wrap${shown ? ' has-bell' : ''}`}>
    {children}
    {shown && <MatchBell match={match} season={season} />}
  </div>
}

export function HeaderBell() {
  const push = usePush()
  if (!push.available) return null
  const statuses = new Map([...push.matchInfo].map(([id, match]) => [id, match.status]))
  const count = headerCount(push.state, statuses)
  return <button type="button" className="push-header-bell"
    aria-label={count ? `Đang nhận thông báo: ${count}` : 'Đang nhận thông báo'}
    onClick={event => push.openList(event.currentTarget)}>
    <BellIcon />{count > 0 && <em aria-hidden="true">{count}</em>}
  </button>
}

export function PushTestButton({ className = '' }) {
  const push = usePush()
  const [result, setResult] = useState(null)
  const [sending, setSending] = useState(false)
  if (!push.available) return null
  return <span className="push-test">
    <button type="button" className={className} disabled={sending} onClick={async () => {
      setSending(true)
      setResult(await push.sendTest())
      setSending(false)
    }}>Gửi thông báo thử</button>
    {result && <span className={result.ok ? 'push-test-ok' : 'push-test-error'} role="status">{result.message}</span>}
  </span>
}
