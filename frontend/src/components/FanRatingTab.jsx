import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { submitFanBallot } from '../api/fanRatings.js'
import { clubShortName } from '../utils/clubView.js'
import {
  ballotSummary,
  clearDraft,
  clubInk,
  eventCaption,
  formatGap,
  formatMark,
  keyToScore,
  loadDraft,
  lockBallot,
  mean,
  nextUnrated,
  saveDraft,
  scoreTone,
} from '../utils/fanRating.js'
import { fanSquad, positionLabel } from '../utils/fanSquad.js'
import { drawShareImage } from '../utils/fanShareImage.js'
import { SAVE_HINTS, browserEnvironment, previewNeedsDataUrl, saveMethod, shareFile } from '../utils/fanSave.js'
import { getInitials } from '../utils/initials.js'
import { clubVisual, matchPlayerValue, matchRating } from '../utils/matchView.js'
import { shortLastName } from '../minigame/grid.js'
import { playerEventSummary } from './EventIcons.jsx'
import './FanRatingTab.css'

const storage = () => { try { return window.localStorage } catch { return null } }
const capitalize = text => text ? text[0].toUpperCase() + text.slice(1) : text
const LAYER_LABELS = { me: 'Bạn', fan: 'Cộng đồng', sofa: 'SofaScore' }
const PHONE = '(max-width: 820px)'

// Comparison cards: 4 fill a 2-column grid, 3 fill a 1- or 3-column grid.
function useCardsShown(ref, active) {
  const [count, setCount] = useState(3)
  useEffect(() => {
    const grid = ref.current
    if (!active || !grid) return undefined
    const update = () => {
      const columns = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
      setCount(columns === 2 ? 4 : 3)
    }
    update()
    const observer = typeof ResizeObserver === 'function' ? new ResizeObserver(update) : null
    observer?.observe(grid)
    return () => observer?.disconnect()
  }, [ref, active])
  return count
}

function Bolt({ left, right }) {
  return <svg aria-hidden="true" viewBox="0 0 72 172" preserveAspectRatio="none">
    <path fill={left} d="M0 0H52L30 172H0Z" />
    <path fill={right} d="M52 0H72V172H16L40 84Z" />
    <path fill="#ffe14d" stroke="#0a171d" strokeWidth="4" strokeLinejoin="round" d="M42-6H66L46 70H62L14 178L30 98H13Z" />
  </svg>
}

const SHIFTS = [0, -6, 6, -12, 12, -18, 18, -24, 24, -36, 36, -48, 48, -60, 60]
const overlaps = (a, b) => a.left < b.right - 0.5 && b.left < a.right - 0.5 && a.top < b.bottom - 0.5 && b.top < a.bottom - 0.5

/** Chooses side (below/above the disc) and a small sideways shift for every name on the pitch. */
function placeNames(pitch, phone) {
  const box = pitch.getBoundingClientRect()
  const nodes = [...pitch.querySelectorAll('.fr-pl')]
  const discs = nodes.map(node => node.querySelector('i').getBoundingClientRect())
  const placed = []
  nodes.forEach((node, index) => {
    const span = node.querySelector('span')
    const sides = phone && node.classList.contains('up') ? ['up', 'down'] : ['down', 'up']
    let best = null
    for (const side of sides) {
      for (const shift of SHIFTS) {
        node.dataset.side = side
        span.style.translate = `calc(-50% + ${shift}px) 0`
        let rect = span.getBoundingClientRect()
        const edge = rect.left < box.left + 3 ? box.left + 3 - rect.left : rect.right > box.right - 3 ? box.right - 3 - rect.right : 0
        if (edge) {
          span.style.translate = `calc(-50% + ${shift + edge}px) 0`
          rect = span.getBoundingClientRect()
        }
        const outside = rect.top < box.top + 2 || rect.bottom > box.bottom - 2 ? 1 : 0
        const hits = outside * 10 + discs.filter((disc, other) => other !== index && overlaps(rect, disc)).length +
          placed.filter(other => overlaps(rect, other)).length
        if (!best || hits < best.hits) best = { side, translate: span.style.translate, hits, rect }
        if (hits === 0) break
      }
      if (best.hits === 0) break
    }
    node.dataset.side = best.side
    span.style.translate = best.translate
    placed.push(best.rect)
  })
}

function blobToDataUrl(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result)
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(blob)
  })
}

function Dialog({ open, onClose, labelledBy, label, className, children }) {
  const ref = useRef(null)
  useEffect(() => {
    const dialog = ref.current
    if (!dialog) return
    if (open && !dialog.open) dialog.showModal()
    if (!open && dialog.open) dialog.close()
  }, [open])
  return <dialog ref={ref} className={className} aria-labelledby={labelledBy} aria-label={label}
    onClose={onClose} onClick={event => { if (event.target === ref.current) onClose() }}>
    {open && children}
  </dialog>
}

export default function FanRatingTab({ match, detail, view, onReload, onClubUpdate }) {
  const clubs = useMemo(() => [
    { clubId: match.homeClubId, name: match.homeClub, players: detail.homePlayers, lineup: detail.homeLineup },
    { clubId: match.awayClubId, name: match.awayClub, players: detail.awayPlayers, lineup: detail.awayLineup },
  ], [match, detail])
  const [teamIndex, setTeamIndex] = useState(0)
  const [drafts, setDrafts] = useState({})
  const [current, setCurrent] = useState({})
  const [layer, setLayer] = useState('me')
  const [showAll, setShowAll] = useState(false)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [sending, setSending] = useState(false)
  const [message, setMessage] = useState('')
  const [share, setShare] = useState(null)
  const sendingRef = useRef(false)
  const rateRef = useRef(null)
  const rootRef = useRef(null)
  const rowsRef = useRef(null)
  const pitchRef = useRef(null)

  const club = clubs[teamIndex]
  const fanClub = view.clubs.find(item => item.clubId === club.clubId) ?? { playerIds: [], myBallot: null, fan: null }
  const squad = useMemo(() => fanSquad(club.players, club.lineup, fanClub.playerIds,
    player => matchPlayerValue(player, 'minutes', detail.evidenceStatus)), [club, fanClub.playerIds, detail.evidenceStatus])
  const shortName = clubShortName(club.name)
  const visual = clubVisual(club.name)
  const ink = clubInk(visual.color)
  const locked = Boolean(fanClub.myBallot)
  const mode = locked ? 'result' : view.state === 'OPEN' ? 'rate' : 'closed'
  // Unsaved scores: in memory once touched, otherwise read straight from localStorage (no empty first frame).
  const scores = useMemo(() => drafts[club.clubId] ?? (locked ? {} : loadDraft(storage(), match.id, club.clubId, fanClub.playerIds)),
    [drafts, club.clubId, locked, match.id, fanClub.playerIds])
  const cur = current[club.clubId] ?? squad.order.find(id => scores[id] == null) ?? squad.order[0]

  const playersById = useMemo(() => new Map([...detail.homePlayers, ...detail.awayPlayers].map(player => [player.playerId, player])), [detail])
  const allEntries = useMemo(() => [...squad.starters, ...squad.bench], [squad])
  const entryById = useMemo(() => new Map(allEntries.map(entry => [entry.player.playerId, entry])), [allEntries])
  const names = useMemo(() => new Map([...playersById].map(([id, player]) => [id, player.playerName])), [playersById])
  const mine = useMemo(() => locked
    ? fanClub.myBallot.scores.map(item => ({ playerId: item.playerId, score: item.score }))
    : [], [locked, fanClub.myBallot])
  const myMap = useMemo(() => new Map(mine.map(item => [item.playerId, item.score])), [mine])
  const fanMap = useMemo(() => new Map((fanClub.fan?.players ?? [])
    .filter(item => item.average != null).map(item => [item.playerId, item.average])), [fanClub.fan])
  const sofaMap = useMemo(() => new Map(club.players
    .map(player => [player.playerId, player.participationStatus === 'PLAYED' ? matchRating(player) : null])
    .filter(([, rating]) => rating != null)), [club.players])

  const layers = mode === 'rate' ? [] : [
    ...(mode === 'result' ? ['me'] : []),
    ...(fanMap.size ? ['fan'] : []),
    ...(sofaMap.size ? ['sofa'] : []),
  ]
  const activeLayer = layers.includes(layer) ? layer : layers[0] ?? null
  const summary = useMemo(() => mode === 'result' ? ballotSummary(mine, fanMap, sofaMap, names) : null,
    [mode, mine, fanMap, sofaMap, names])

  // The server holds the ballot: unsaved scores for this club are no longer needed.
  useEffect(() => {
    if (locked) clearDraft(storage(), match.id, club.clubId)
  }, [locked, match.id, club.clubId])

  // Phone, not locked yet: when the tab opens, bring the team picker right under the sticky menu so the
  // pitch shows above the pinned score panel.
  const scrolledRef = useRef(false)
  useEffect(() => {
    if (scrolledRef.current || mode !== 'rate' || !window.matchMedia?.(PHONE).matches) return
    // After the tab's first layout (pinned panel padding, match page reflow), or the scroll gets cancelled.
    let frame = requestAnimationFrame(() => {
      frame = requestAnimationFrame(() => {
        const root = rootRef.current
        if (!root) return
        scrolledRef.current = true
        const header = document.querySelector('.site-header')
        const headerBottom = header && getComputedStyle(header).position === 'sticky' ? header.getBoundingClientRect().bottom : 0
        const top = root.getBoundingClientRect().top + window.scrollY - headerBottom - 6
        const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
        window.scrollTo({ top: Math.max(0, top), behavior: reduce ? 'auto' : 'smooth' })
      })
    })
    return () => cancelAnimationFrame(frame)
  }, [mode])

  const give = useCallback(value => {
    if (mode !== 'rate' || cur == null || !squad.ratable.has(cur)) return
    const next = { ...scores, [cur]: value }
    setDrafts(previous => ({ ...previous, [club.clubId]: next }))
    saveDraft(storage(), match.id, club.clubId, next)
    setCurrent(previous => ({ ...previous, [club.clubId]: nextUnrated(squad.order, next, cur) }))
    setMessage('')
  }, [mode, cur, squad, scores, club.clubId, match.id])

  // Keyboard scoring only while this tab is rendered, no dialog is open and focus is not in a text field.
  useEffect(() => {
    if (mode !== 'rate') return undefined
    const onKey = event => {
      if (event.ctrlKey || event.metaKey || event.altKey || event.repeat) return
      if (document.querySelector('dialog[open]')) return
      const target = event.target
      if (target instanceof HTMLElement && (target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName))) return
      const value = keyToScore(event)
      if (value == null) return
      event.preventDefault()
      give(value)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [mode, give])

  // ≤ 820 px the score panel is pinned to the bottom: reserve its height so it never covers the page end.
  useEffect(() => {
    const panel = rateRef.current
    if (mode !== 'rate' || !panel) return undefined
    const root = document.documentElement
    const update = () => root.style.setProperty('--fr-sheet-h', `${panel.offsetHeight}px`)
    update()
    document.body.classList.add('fr-sheet-open')
    const observer = typeof ResizeObserver === 'function' ? new ResizeObserver(update) : null
    observer?.observe(panel)
    return () => {
      observer?.disconnect()
      document.body.classList.remove('fr-sheet-open')
      root.style.removeProperty('--fr-sheet-h')
    }
  }, [mode])

  // Each name sits under its disc, or above it, nudged sideways if needed: never off the pitch, never on
  // another disc or name. Discs stay where the formation puts them.
  useLayoutEffect(() => {
    const pitch = pitchRef.current
    if (!pitch) return undefined
    const fit = () => placeNames(pitch, Boolean(window.matchMedia?.(PHONE).matches))
    fit()
    document.fonts?.ready.then(fit).catch(() => {})
    const observer = typeof ResizeObserver === 'function' ? new ResizeObserver(fit) : null
    observer?.observe(pitch)
    return () => observer?.disconnect()
  }, [squad, mode])

  const chooseTeam = index => {
    setTeamIndex(index)
    setShowAll(false)
    setMessage('')
  }

  const rated = squad.order.filter(id => scores[id] != null)
  const left = squad.order.length - rated.length
  const draftAverage = mean(rated.map(id => scores[id]))

  async function confirmLock() {
    if (sendingRef.current) return
    sendingRef.current = true
    setSending(true)
    setMessage('')
    const payload = rated.map(playerId => ({ playerId, score: scores[playerId] }))
    try {
      const outcome = await lockBallot({
        clubId: club.clubId,
        submit: () => submitFanBallot(match.id, club.clubId, payload),
        reload: onReload,
      })
      if (outcome.locked) {
        clearDraft(storage(), match.id, club.clubId)
        setDrafts(previous => ({ ...previous, [club.clubId]: {} }))
        onClubUpdate(outcome.club)
        setLayer('me')
      } else {
        setMessage(outcome.message)
      }
    } finally {
      sendingRef.current = false
      setSending(false)
      setConfirmOpen(false)
    }
  }

  async function openShare() {
    const entries = squad.starters.map(entry => ({
      name: shortLastName(entry.player.playerName),
      score: myMap.get(entry.player.playerId) ?? null,
      across: entry.across,
      row: entry.row,
    }))
    const home = clubShortName(match.homeClub), away = clubShortName(match.awayClub)
    try {
      const blob = await drawShareImage({
        teamName: shortName,
        clubColor: visual.color,
        matchLine: `${home} ${match.homeGoals} – ${match.awayGoals} ${away}`,
        entries,
        rows: squad.rows,
      })
      const file = new File([blob], `prismaxi-cham-diem-${shortName.toLowerCase().replace(/[^a-z0-9]+/g, '-')}.png`, { type: 'image/png' })
      const env = browserEnvironment(file)
      const method = saveMethod(env)
      // Everything is ready before the popup opens: navigator.share must run inside the click itself.
      const blobUrl = URL.createObjectURL(blob)
      const src = previewNeedsDataUrl(method) ? await blobToDataUrl(blob) : blobUrl
      setShare({ src, blobUrl, file, method, canShare: method === 'download' && env.canShareFiles })
    } catch {
      setMessage('Không tạo được ảnh.')
    }
  }

  function closeShare() {
    setShare(previous => {
      // A download may still be reading the blob after the popup closes: release it later.
      if (previous) setTimeout(() => URL.revokeObjectURL(previous.blobUrl), 60_000)
      return null
    })
  }

  function saveByShare() {
    if (!share) return
    shareFile(share.file).then(outcome => {
      if (outcome === 'failed') setShare(previous => previous && { ...previous, method: 'hold' })
    })
  }

  const valueFor = playerId => mode === 'rate' ? scores[playerId]
    : activeLayer === 'me' ? myMap.get(playerId) : activeLayer === 'fan' ? fanMap.get(playerId) : activeLayer === 'sofa' ? sofaMap.get(playerId) : undefined
  const textFor = value => mode === 'rate' || activeLayer === 'me' ? formatMark(value) : value.toFixed(1)

  function node(entry) {
    const { player } = entry
    const id = player.playerId
    const value = valueFor(id)
    const has = value != null
    const ratable = squad.ratable.has(id)
    const selected = mode === 'rate' && id === cur
    // Phones: the keeper keeps the touchline, outfield lines start a little further out so his name fits.
    const style = { '--along': entry.along, '--along-phone': entry.along === 0 ? 0 : 0.06 + 0.94 * entry.along, top: `${Math.min(Math.max(entry.across * 100, 9), 91)}%` }
    const disc = <i style={has ? { background: scoreTone(value), color: '#10201c' } : { background: ink.background, color: ink.color }}>
      {has ? textFor(value) : getInitials(player.playerName)}
    </i>
    const label = <span>{shortLastName(player.playerName)}</span>
    const className = `fr-pl${has ? ' has' : ''}${selected ? ' on' : ''}${ratable ? '' : ' off'}${entry.labelUp ? ' up' : ''}`
    if (mode === 'rate') {
      return <button key={id} type="button" className={className} style={style} disabled={!ratable}
        aria-pressed={selected} onClick={() => setCurrent(previous => ({ ...previous, [club.clubId]: id }))}
        aria-label={`Chấm ${player.playerName}${has ? `, đang cho ${formatMark(value)}` : ''}`}>{disc}{label}</button>
    }
    return <div key={id} className={className} style={style}
      aria-label={`${player.playerName}${has ? `, ${LAYER_LABELS[activeLayer]} ${textFor(value)}` : ''}`} role="img">{disc}{label}</div>
  }

  function sub(entry) {
    const { player } = entry
    const id = player.playerId
    const value = valueFor(id)
    const ratable = squad.ratable.has(id)
    const chip = value != null && <span className="fr-s" style={{ background: scoreTone(value) }}>{textFor(value)}</span>
    const name = shortLastName(player.playerName)
    if (mode === 'rate') {
      return <button key={id} type="button" disabled={!ratable} className={`${id === cur ? 'on' : ''}${ratable ? '' : ' off'}`}
        aria-pressed={id === cur} aria-label={`Chấm ${player.playerName}${value != null ? `, đang cho ${formatMark(value)}` : ''}`}
        onClick={() => setCurrent(previous => ({ ...previous, [club.clubId]: id }))}>{chip}<span className="fr-sn">{name}</span></button>
    }
    return <div key={id} className={ratable ? '' : 'off'}>{chip}<span className="fr-sn">{name}</span></div>
  }

  const curEntry = entryById.get(cur)
  const curPlayer = curEntry?.player
  const curMinutes = curPlayer ? matchPlayerValue(curPlayer, 'minutes', detail.evidenceStatus) : null
  const info = curEntry ? [positionLabel(curEntry), curMinutes != null ? `${curMinutes} phút` : null,
    playerEventSummary(curPlayer, detail.evidenceStatus)].filter(Boolean).join(' · ') : ''
  const markButton = value => <button key={value} type="button" className={scores[cur] === value ? 'on' : ''}
    style={scores[cur] === value ? { background: scoreTone(value), color: '#10201c' } : undefined}
    aria-pressed={scores[cur] === value} aria-label={`Cho ${formatMark(value)} điểm`} onClick={() => give(value)}>{formatMark(value)}</button>

  const baseLabel = summary?.base === 'sofa' ? 'SofaScore' : 'Cộng đồng'
  const rows = summary?.rows ?? []
  const hasCards = mode === 'result' && Boolean(summary?.base) && rows.length > 0
  const cardsShown = useCardsShown(rowsRef, hasCards)
  const shownRows = showAll ? rows : rows.slice(0, cardsShown)

  return <div className="fr" ref={rootRef}>
    <section className={`fr-play${mode === 'rate' ? '' : ' lock'}${mode === 'closed' ? ' wide' : ''}`}>
      <div>
        <div className="fr-heads">
          <div className="fr-pick" role="group" aria-label="Chọn đội">
            {clubs.map((item, index) => <button key={item.clubId} type="button" aria-pressed={index === teamIndex}
              onClick={() => chooseTeam(index)}>{clubShortName(item.name)}</button>)}
          </div>
          {layers.length > 0 && <div className="fr-pick fr-view" role="group" aria-label="Điểm hiển thị trên sân">
            {layers.map(item => <button key={item} type="button" aria-pressed={item === activeLayer}
              onClick={() => setLayer(item)}>{LAYER_LABELS[item]}</button>)}
          </div>}
        </div>
        <div className="fr-pitch" ref={pitchRef}>
          <svg aria-hidden="true" viewBox="0 0 620 452" preserveAspectRatio="none">
            <rect x="10" y="10" width="600" height="432" />
            <path d="M310 10V442M10 106H106V346H10M10 170H44V282H10M610 106H514V346H610M610 170H576V282H610" />
            <circle cx="310" cy="226" r="62" />
          </svg>
          {squad.starters.map(node)}
        </div>
        {squad.bench.length > 0 && <div className="fr-subs">{squad.bench.map(sub)}</div>}
      </div>

      {mode === 'rate' && <div className="fr-side fr-rate" ref={rateRef}>
        {curPlayer && <div className="fr-who">
          <i style={{ background: ink.background, color: ink.color }} aria-hidden="true">{getInitials(curPlayer.playerName)}</i>
          <div><h2>{curPlayer.playerName}</h2><p>{info}</p></div>
        </div>}
        <div className="fr-marks" role="group" aria-label={curPlayer ? `Điểm cho ${curPlayer.playerName}` : 'Điểm'}>
          {Array.from({ length: 10 }, (_, index) => index + 1).map(value => <div key={value}>
            {markButton(value)}{value < 10 && markButton(value + 0.5)}
          </div>)}
        </div>
        <div className="fr-end">
          <div className="fr-kv fr-count"><span>Đã chấm</span><b>{rated.length}/{squad.order.length}</b></div>
          <div className="fr-bar" aria-hidden="true"><i style={{ width: `${squad.order.length ? rated.length / squad.order.length * 100 : 0}%` }} /></div>
          <button type="button" className="fr-main" disabled={!rated.length || sending} onClick={() => setConfirmOpen(true)}>Chốt điểm</button>
          {message && <p className="fr-msg" role="alert">{message}</p>}
        </div>
      </div>}

      {mode === 'result' && summary && <div className="fr-side">
        <div className="fr-big"><h2>Bạn chấm {shortName}</h2><b>{summary.myAverage.toFixed(1)}</b></div>
        {summary.title && <div className="fr-mood">{summary.title}</div>}
        <div>
          {summary.fanAverage != null && <div className="fr-kv"><span>Cộng đồng chấm</span><b>{summary.fanAverage.toFixed(1)}</b></div>}
          {summary.sofaAverage != null && <div className="fr-kv"><span>SofaScore chấm</span><b>{summary.sofaAverage.toFixed(1)}</b></div>}
          <div className="fr-kv"><span>Hay nhất</span><b>{shortLastName(names.get(summary.best.playerId) ?? '')} {formatMark(summary.best.score)}</b></div>
          <div className="fr-kv"><span>Tệ nhất</span><b>{shortLastName(names.get(summary.worst.playerId) ?? '')} {formatMark(summary.worst.score)}</b></div>
        </div>
        <div className="fr-end">
          <button type="button" className="fr-main" onClick={openShare}>Tạo ảnh chia sẻ</button>
          {message && <p className="fr-msg" role="alert">{message}</p>}
        </div>
      </div>}
    </section>

    {hasCards && <section className="fr-cmp">
      <h2>{summary.base === 'sofa' ? 'Bạn khác SofaScore ở đâu?' : 'Bạn khác cộng đồng ở đâu?'}</h2>
      <div className="fr-rows" ref={rowsRef}>
        {shownRows.map((row, index) => {
          const entry = entryById.get(row.playerId)
          const player = playersById.get(row.playerId)
          const minutes = player ? matchPlayerValue(player, 'minutes', detail.evidenceStatus) : null
          const events = player ? playerEventSummary(player, detail.evidenceStatus) : ''
          const caption = events ? eventCaption(events)
            : [entry ? positionLabel(entry) : null, minutes != null ? `${minutes} phút` : null].filter(Boolean).join(' · ')
          return <article key={row.playerId} className="fr-vs">
            <header data-n={index + 1} style={{ background: ink.background, color: ink.color }}>
              <i aria-hidden="true">{getInitials(names.get(row.playerId) ?? '')}</i>
              <div><h3>{names.get(row.playerId)}</h3><small>{caption}</small></div>
            </header>
            <div className="fr-duel">
              <p style={{ background: scoreTone(row.score) }}><b>{formatMark(row.score)}</b>Bạn</p>
              <Bolt left={scoreTone(row.score)} right={scoreTone(row.base)} />
              <p style={{ background: scoreTone(row.base) }}><b>{row.base.toFixed(1)}</b>{baseLabel}</p>
              <strong>{capitalize(row.label)} {formatGap(row.gap)}</strong>
            </div>
            {summary.base === 'sofa' && row.fan != null && <div className="fr-third">Cộng đồng
              <span className="fr-s" style={{ background: scoreTone(row.fan) }}>{row.fan.toFixed(1)}</span></div>}
          </article>
        })}
      </div>
      {rows.length > cardsShown && <button type="button" className="fr-ghost fr-more" onClick={() => setShowAll(value => !value)}>
        {showAll ? 'Thu gọn' : `Xem cả ${rows.length} cầu thủ`}</button>}
    </section>}

    <Dialog open={confirmOpen} onClose={() => { if (!sendingRef.current) setConfirmOpen(false) }} labelledBy="fr-ask-title" className="fr-dialog">
      <div className="fr-ask">
        <h2 id="fr-ask-title">Chốt điểm {shortName}?</h2>
        {left > 0 && <p>Còn {left} người chưa chấm</p>}
        <b>{draftAverage == null ? '–' : draftAverage.toFixed(1)}</b>
        <p>Chốt rồi là không sửa được.</p>
        <div>
          <button type="button" className="fr-ghost" disabled={sending} onClick={() => setConfirmOpen(false)}>Xem lại</button>
          <button type="button" className="fr-main" disabled={sending} onClick={confirmLock}>Chốt</button>
        </div>
      </div>
    </Dialog>

    <Dialog open={Boolean(share)} onClose={closeShare} label="Ảnh chia sẻ"
      className={`fr-dialog${share?.method === 'screenshot' ? ' fr-dialog-full' : ''}`}>
      {share && (share.method === 'screenshot'
        ? <div className="fr-share fr-share-full">
          <div className="fr-share-top">
            <p>{SAVE_HINTS.screenshot}</p>
            <button type="button" className="fr-ghost fr-close" onClick={closeShare}>Đóng</button>
          </div>
          <img src={share.src} alt={`Ảnh chia sẻ điểm ${shortName}`} width="390" height="693" />
        </div>
        : <div className="fr-share">
          <img src={share.src} alt={`Ảnh chia sẻ điểm ${shortName}`} width="390" height="693" />
          {share.method === 'hold' && <p>{SAVE_HINTS.hold}</p>}
          <div>
            {share.method === 'download' && <a className="fr-main" href={share.blobUrl} download={share.file.name}>Tải ảnh</a>}
            {share.method === 'share' && <button type="button" className="fr-main" onClick={saveByShare}>Lưu ảnh</button>}
            {share.canShare && <button type="button" className="fr-main" onClick={() => { shareFile(share.file) }}>Chia sẻ</button>}
            <button type="button" className="fr-ghost" onClick={closeShare}>Đóng</button>
          </div>
        </div>)}
    </Dialog>
  </div>
}
