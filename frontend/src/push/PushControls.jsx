import { useEffect, useRef, useState } from 'react'
import { usePush } from './PushProvider.jsx'
import { badgeText, matchBellEligible } from '../utils/push.js'
import PushInbox from './PushInbox.jsx'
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

/** Header: the unread count; opens the notification box (or the help sheet on a device that cannot receive). */
export function HeaderBell() {
  const push = usePush()
  const [open, setOpen] = useState(false)
  const [motion, play] = useBellMotion()
  const button = useRef(null)
  const playRef = useRef(play)
  playRef.current = play
  // A new message (the inbox reloaded with more unread): the bell rings.
  useEffect(() => { if (push.ring) playRef.current(true) }, [push.ring])
  if (!push.available) return null
  const badge = badgeText(push.unread)
  return <div className="push-bell-wrap">
    <button ref={button} type="button" className={`push-header-bell${motion}`} aria-haspopup="dialog" aria-expanded={open}
      aria-label={push.unread > 0 ? `Thông báo, ${push.unread} chưa đọc` : 'Thông báo'}
      onClick={event => {
        if (open) setOpen(false)
        else if (!push.helpInstead(event.currentTarget)) setOpen(true)
      }}>
      <BellIcon />{badge && <em aria-hidden="true">{badge}</em>}
    </button>
    {open && <PushInbox bell={button.current} onClose={focusBell => {
      setOpen(false)
      if (focusBell) button.current?.focus()
    }} />}
  </div>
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
