import { useEffect, useId, useRef, useState } from 'react'
import { usePush } from './PushProvider.jsx'
import { Crest, SwitchRow } from './PushDialogs.jsx'
import { clubOn, matchOn } from './display.js'
import { openLink } from './browser.js'
import { bellFromMatch, inboxGroups, inboxTime, individualMatchIds, opensRatingTab } from '../utils/push.js'
import { clubShortName } from '../utils/clubView.js'

function Icon({ d }) {
  return <svg className="push-icon" viewBox="0 0 24 24" aria-hidden="true"><path d={d} /></svg>
}
const GEAR = 'M4 7h9M19 7h1M4 17h1M11 17h9M16 4a3 3 0 1 0 0 6a3 3 0 1 0 0-6M8 14a3 3 0 1 0 0 6a3 3 0 1 0 0-6'
const CLOSE = 'M6 6l12 12M18 6L6 18'
const BACK = 'M15 5l-7 7 7 7'
const DOWN = 'M6 9l6 6 6-6'
const BELL = 'M6 9a6 6 0 0 1 12 0c0 6 2.5 7 2.5 7h-17S6 15 6 9M10 20a2.2 2.2 0 0 0 4 0'

const WHEN = [['kickoff', 'Sắp đá'], ['goals', 'Bàn thắng'], ['redCards', 'Thẻ đỏ'], ['fullTime', 'Hết trận'],
  ['night', 'Báo cả lúc 2h – 7h']]

function Stack({ match, fresh, now, onOpen }) {
  const [expanded, setExpanded] = useState(false)
  const [latest, ...older] = match.items
  const isNew = fresh?.has(latest.id) || !latest.read
  return <div className="push-stack">
    <button type="button" className={`push-nt${isNew ? ' is-new' : ''}`} onClick={() => onOpen(latest.url)}>
      <span className="push-duo" aria-hidden="true"><Crest name={match.home.name} /><Crest name={match.away.name} /></span>
      <span className="push-tx">
        {isNew && <span className="push-sr">Mới. </span>}
        <b>{latest.title}</b>
        <small><span>{latest.body}</span><time dateTime={latest.createdAt}>{inboxTime(latest.createdAt, now)}</time></small>
        {opensRatingTab(latest) && <span className="push-go">Chấm điểm</span>}
      </span>
    </button>
    {older.length > 0 && expanded && <div className="push-old">
      {older.map(item => <button type="button" key={item.id} onClick={() => onOpen(item.url)}>
        <b>{item.title}</b>
        <small><span>{item.body}</span><time dateTime={item.createdAt}>{inboxTime(item.createdAt, now)}</time></small>
      </button>)}
    </div>}
    {older.length > 0 && <button type="button" className="push-more" aria-expanded={expanded}
      onClick={() => setExpanded(open => !open)}>
      {expanded ? 'Thu gọn' : `${older.length} thông báo trước`}<Icon d={DOWN} />
    </button>}
  </div>
}

function InboxList({ titleId, onSettings, onClose, onOpen }) {
  const push = usePush()
  const matches = push.inbox?.matches ?? []
  const now = new Date()
  return <>
    <header className="push-box-head">
      <h2 id={titleId}>Thông báo</h2>
      <button type="button" className="push-ib" aria-label="Cài đặt thông báo" onClick={onSettings}><Icon d={GEAR} /></button>
      <button type="button" className="push-ib push-x" aria-label="Đóng" onClick={onClose}><Icon d={CLOSE} /></button>
    </header>
    <div className="push-scroll">
      {matches.length === 0
        ? <p className="push-none"><Icon d={BELL} />Chưa có thông báo nào</p>
        : inboxGroups(matches, now).map(group => <section key={group.label} aria-label={group.label}>
          <h3>{group.label}</h3>
          {group.matches.map(match => <Stack key={match.fixtureId} match={match} fresh={push.fresh} now={now} onOpen={onOpen} />)}
        </section>)}
    </div>
  </>
}

function InboxSettings({ titleId, onBack }) {
  const push = usePush()
  const { state, pending, clubNames, loadClubNames } = push
  useEffect(() => { if (state.clubs.length) loadClubNames() }, [state.clubs.length, loadClubNames])
  const bells = individualMatchIds(state).map(id => state.matches.find(bell => bell.fixtureId === id))
  const empty = state.clubs.length === 0 && bells.length === 0
  return <>
    <header className="push-box-head is-back">
      <button type="button" className="push-ib" aria-label="Quay lại" onClick={onBack}><Icon d={BACK} /></button>
      <h2 id={titleId}>Cài đặt thông báo</h2>
    </header>
    <div className="push-set">
      <h3>Đang nhận</h3>
      <div className="push-list">
        {state.clubs.map(clubId => {
          const name = clubNames?.get(clubId) ?? ''
          const short = clubShortName(name)
          const on = clubOn(push, clubId)
          return <SwitchRow key={`c${clubId}`} on={on} busy={`club:${clubId}` in pending} label={short || 'Câu lạc bộ'}
            onToggle={trigger => (on ? push.askUnfollow({ id: clubId, name: short }, trigger) : push.follow(clubId, trigger))}>
            <Crest name={name} /><span className="push-opt-label">{short}</span>
          </SwitchRow>
        })}
        {bells.map(bell => {
          const match = bellFromMatch(bell)
          const label = `${clubShortName(bell.home.name)} – ${clubShortName(bell.away.name)}`
          const on = matchOn(push, match)
          return <SwitchRow key={`m${bell.fixtureId}`} on={on} busy={`match:${bell.fixtureId}` in pending} label={label}
            onToggle={trigger => push.setMatch(match, !on, trigger)}>
            <span className="push-opt-label">{label}</span>
          </SwitchRow>
        })}
        {empty && <p className="push-empty">Chưa theo dõi đội nào</p>}
      </div>
      <h3>Báo khi</h3>
      <div className="push-list">
        {WHEN.map(([name, label]) => {
          const on = pending[`pref:${name}`] ?? state.preferences[name]
          return <SwitchRow key={name} label={label} busy={`pref:${name}` in pending} on={on}
            onToggle={() => push.setPreference(name, !on)}>
            <span className="push-opt-label">{label}</span>
          </SwitchRow>
        })}
      </div>
    </div>
  </>
}

/**
 * The header's notification box: a drop-down under the bell, full screen at 600 px and below. Esc, a click
 * outside or the close button closes it; focus goes back to the bell. A sheet opened from it (unfollow) is a
 * native modal dialog: clicks and Esc there belong to that dialog.
 */
export default function PushInbox({ bell, onClose }) {
  const push = usePush()
  const [view, setView] = useState('list')
  const titleId = useId()
  const box = useRef(null)
  const closeRef = useRef(onClose)
  closeRef.current = onClose
  const opened = useRef(push.inboxOpened)
  const closed = useRef(push.inboxClosed)

  // Closing waits one tick: a StrictMode re-run of this effect (same box, mounted again) cancels it.
  const closing = useRef(0)
  useEffect(() => {
    clearTimeout(closing.current)
    opened.current()
    const done = closed.current
    return () => { closing.current = setTimeout(done, 0) }
  }, [])

  useEffect(() => { box.current?.focus() }, [view])

  useEffect(() => {
    const outside = event => {
      const target = event.target
      if (!target.isConnected || box.current?.contains(target) || bell?.contains(target) || target.closest?.('dialog')) return
      closeRef.current(false)
    }
    const escape = event => {
      if (event.key !== 'Escape' || document.querySelector('dialog[open]')) return
      event.preventDefault()
      closeRef.current(true)
    }
    document.addEventListener('click', outside)
    document.addEventListener('keydown', escape)
    return () => {
      document.removeEventListener('click', outside)
      document.removeEventListener('keydown', escape)
    }
  }, [bell])

  const open = url => { closeRef.current(false); openLink(url) }

  return <div ref={box} className="push-box" role="dialog" aria-labelledby={titleId} tabIndex={-1}>
    {view === 'list'
      ? <InboxList titleId={titleId} onSettings={() => setView('settings')} onClose={() => closeRef.current(true)} onOpen={open} />
      : <InboxSettings titleId={titleId} onBack={() => setView('list')} />}
  </div>
}
