import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { fetchTeamOfWeek, fetchWorstOfWeek } from '../api/teamOfWeek.js'
import { useApiResource } from '../hooks/useApiResource.js'
import { useCompletedGameweeks } from '../hooks/useCompletedGameweeks.js'
import { buildTooltipModel, teamOfWeekGameweek, towRatingTone } from '../fantasy/teamOfWeek.js'
import { formationSlots } from '../fantasy/lineup.js'
import { playerDetailHash } from '../utils/playerRoute.js'
import { clubVisual } from '../utils/matchView.js'
import { getInitials } from '../utils/initials.js'
import Pitch from './FantasyPitch.jsx'
import PlayerAvatar, { clubColor } from './FantasyPlayerAvatar.jsx'
import './TeamOfWeek.css'

const slots = formationSlots('4-3-3')
const TOOLTIP_ID = 'tow-player-tooltip'

function isTouchDevice() {
  return typeof window !== 'undefined' && Boolean(window.matchMedia?.('(hover: none)').matches)
}

function CardValue({ cards }) {
  if (!cards || cards.missing || (cards.yellow <= 0 && cards.red <= 0)) return '–'
  return (
    <span className="tow-cards">
      {cards.yellow > 0 && <span className="tow-card tow-card-y" aria-label={`${cards.yellow} thẻ vàng`} />}
      {cards.red > 0 && <span className="tow-card tow-card-r" aria-label={`${cards.red} thẻ đỏ`} />}
    </span>
  )
}

export default function TeamOfWeek({ mode = 'best', selection, onGameweekChange }) {
  const isWorst = mode === 'worst'
  const { weeks, status: calendarStatus, error: calendarError, reload: reloadCalendar } = useCompletedGameweeks()
  const gameweek = teamOfWeekGameweek(weeks, selection)
  const [activeSlot, setActiveSlot] = useState(null)
  const pitchRef = useRef(null)
  const tipRef = useRef(null)

  useEffect(() => {
    if (calendarStatus === 'success' && selection !== null && selection !== gameweek) onGameweekChange(gameweek)
  }, [calendarStatus, selection, gameweek, onGameweekChange])

  useEffect(() => { setActiveSlot(null) }, [mode, gameweek])

  const request = useCallback(signal => {
    if (gameweek === null) return Promise.resolve(null)
    return isWorst ? fetchWorstOfWeek(gameweek, signal) : fetchTeamOfWeek(gameweek, signal)
  }, [gameweek, isWorst])

  const { data: response, status, error, reload: reloadTeam } = useApiResource(request)
  const reload = useCallback(() => { reloadCalendar(); reloadTeam() }, [reloadCalendar, reloadTeam])
  // Never render an earlier request's team under a newly selected round.
  const data = response?.gameweek === gameweek ? response : null

  useEffect(() => {
    const refresh = () => { if (document.visibilityState === 'visible') reload() }
    const timer = setInterval(refresh, 60000)
    document.addEventListener('visibilitychange', refresh)
    window.addEventListener('prismaxi-results-published', refresh)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', refresh)
      window.removeEventListener('prismaxi-results-published', refresh)
    }
  }, [reload])

  useEffect(() => {
    if (!activeSlot) return undefined
    function handleOutside(event) {
      if (!event.target?.closest?.('.tow-player-interactive')) setActiveSlot(null)
    }
    function handleKeyDown(event) {
      if (event.key === 'Escape') setActiveSlot(null)
    }
    document.addEventListener('pointerdown', handleOutside)
    document.addEventListener('keydown', handleKeyDown)
    return () => {
      document.removeEventListener('pointerdown', handleOutside)
      document.removeEventListener('keydown', handleKeyDown)
    }
  }, [activeSlot])

  const bySlot = new Map(data?.picks.map(pick => [pick.slot, pick.player]) ?? [])
  const filled = data?.picks.filter(pick => pick.player !== null).length ?? 0
  const activePlayer = activeSlot ? bySlot.get(activeSlot) ?? null : null
  const activeSlotMeta = activeSlot ? slots.find(s => s.position === activeSlot) ?? null : null
  const tip = activePlayer && data ? buildTooltipModel(activeSlot, activePlayer, data.gameweek, mode) : null

  useLayoutEffect(() => {
    const pitchEl = pitchRef.current
    const tipEl = tipRef.current
    if (!pitchEl || !tipEl || !activeSlotMeta || !tip) return
    const W = pitchEl.clientWidth
    const H = pitchEl.clientHeight
    const tw = tipEl.offsetWidth || 280
    const th = tipEl.offsetHeight || 220
    const cx = (activeSlotMeta.x / 100) * W
    const cy = (activeSlotMeta.y / 100) * H
    const left = Math.min(Math.max(cx - tw / 2, 8), Math.max(8, W - tw - 8))
    let top = cy - th - 46
    if (top < 8) top = Math.min(cy + 52, Math.max(8, H - th - 8))
    tipEl.style.left = `${left}px`
    tipEl.style.top = `${top}px`
  }, [activeSlotMeta, tip])

  function handlePlayerClick(event, slotPosition) {
    if (isTouchDevice() && activeSlot !== slotPosition) {
      event.preventDefault()
      setActiveSlot(slotPosition)
    }
  }

  function handleMouseEnter(slotPosition) {
    if (!isTouchDevice()) setActiveSlot(slotPosition)
  }

  function handleMouseLeave() {
    if (!isTouchDevice()) setActiveSlot(null)
  }

  const sideTitle = isWorst ? 'Cầu thủ tệ nhất' : 'Cầu thủ tiêu biểu'
  const sideMeta = data?.totalRating !== null && data?.totalRating !== undefined
    ? `${filled}/11 · tổng ${data.totalRating.toFixed(1)}`
    : `${filled}/11`
  const subtitle = isWorst ? "4-3-3 · SofaScore · đá chính từ 45'" : '4-3-3 · SofaScore'
  const ruleNote = isWorst
    ? 'Chỉ xét cầu thủ đá chính, ra sân từ 45 phút trở lên và có rating. Mỗi cầu thủ chỉ xếp vào vị trí họ được phép đá.'
    : 'Rating SofaScore cao nhất ở từng vị trí trong vòng.'
  const selectId = isWorst ? 'tow-worst-gameweek' : 'tow-gameweek'

  return <div className={`team-of-week${isWorst ? ' tow-worst' : ''}`}>
    <div className="tow-controls"><label htmlFor={selectId}>Gameweek <select id={selectId} value={gameweek ?? ''}
      disabled={weeks.length === 0 || calendarStatus === 'error'} onChange={event => onGameweekChange(Number(event.target.value))}>
      {weeks.length === 0 && <option value="">Chưa có vòng kết thúc</option>}
      {weeks.map(week => <option key={week} value={week}>GW{week}</option>)}</select></label>
      <span>{subtitle}</span><button type="button" className="fantasy-clear" onClick={reload} disabled={status === 'loading' || calendarStatus === 'loading'}>Làm mới</button></div>
    {calendarStatus === 'loading' && weeks.length === 0 && <div className="fantasy-card tow-state" role="status">Đang kiểm tra lịch Premier League 2026/27…</div>}
    {calendarStatus === 'success' && gameweek === null && <div className="fantasy-card tow-state" role="status">Chưa có Gameweek nào kết thúc toàn bộ 10 trận.</div>}
    {gameweek !== null && calendarStatus !== 'error' && (status === 'loading' || status === 'success' && !data) && <div className="fantasy-card tow-state" role="status"><span className="spinner" aria-hidden="true" /><strong>Đang tải đội hình GW{gameweek}…</strong></div>}
    {(calendarStatus === 'error' || gameweek !== null && status === 'error') && <div className="fantasy-card tow-state" role="alert"><strong>{calendarStatus === 'error' ? 'Không tải được lịch vòng đấu' : 'Không tải được đội hình'}</strong><p>{calendarError || error}</p><button className="fantasy-primary" type="button" onClick={reload}>Thử lại</button></div>}
    {calendarStatus !== 'error' && status === 'success' && data && <>
      {data.status === 'INSUFFICIENT_DATA' && <div className="fantasy-message tow-missing" role="status"><strong>Chưa đủ dữ liệu để xếp 11 người đúng vị trí.</strong>
        <p>Các ô chưa xếp được: {data.missingSlots.join(', ')}.</p></div>}
      {data.status === 'MULTIPLE_MATCHES' && <div className="fantasy-message" role="alert"><strong>Cần chốt cách tính rating cho cầu thủ có nhiều trận trong vòng.</strong>
        {data.conflicts.map(conflict => <p key={conflict.playerId}>{conflict.name} (#{conflict.playerId}): trận {conflict.fixtureIds.join(', ')}.</p>)}</div>}
      {data.recordedFixtures < 10 && <p className="tow-note">Vòng đấu chưa có đủ 10 trận được ghi nhận.</p>}
      {data.status !== 'MULTIPLE_MATCHES' && <div className="fantasy-main">
        <div className="fantasy-pitch tow-pitch" ref={pitchRef}
          aria-label={`${isWorst ? 'Đội hình tệ nhất' : 'Đội hình tiêu biểu'} GW${data.gameweek}, sơ đồ 4-3-3`}><Pitch />
          {slots.map(slot => {
            const player = bySlot.get(slot.position)
            const isActive = activeSlot === slot.position
            const worstRatingClass = isWorst && player ? `tow-rt-${towRatingTone(player.rating, 'worst')}` : undefined
            const content = <><span className={`fantasy-position fantasy-position-${slot.group}`}>{slot.position}</span>
              <PlayerAvatar player={player} rating={player?.rating} ratingClass={worstRatingClass} /><span className="fantasy-slot-name">{player?.name ?? 'Thiếu dữ liệu'}</span>
              {player && <span className="tow-pitch-club" title={player.club}>{clubVisual(player.club).code}</span>}</>
            const style = { left: `${slot.x}%`, top: `${slot.y}%` }
            return player ? <a
              className={`fantasy-slot tow-player-interactive${isActive ? ' tow-hl' : ''}`}
              key={slot.key}
              style={style}
              href={playerDetailHash(player.playerId, 2026, '#fantasy')}
              aria-label={`${slot.position}: ${player.name}, ${player.club}, rating ${player.rating.toFixed(2)}`}
              aria-describedby={isActive ? TOOLTIP_ID : undefined}
              onMouseEnter={() => handleMouseEnter(slot.position)}
              onMouseLeave={handleMouseLeave}
              onFocus={() => setActiveSlot(slot.position)}
              onBlur={() => setActiveSlot(null)}
              onClick={event => handlePlayerClick(event, slot.position)}
            >{content}</a> :
              <span className="fantasy-slot tow-empty-slot" key={slot.key} style={style} aria-label={`${slot.position}: chưa có cầu thủ phù hợp`}>{content}</span>
          })}
          {tip && (
            <div id={TOOLTIP_ID} role="tooltip" className="tow-tip tow-tip-on" ref={tipRef}>
              <div className="tow-tip-bar" style={{ background: clubColor(tip.clubId) }} />
              <div className="tow-tip-hd">
                <span className="tow-tip-av" style={{ background: clubColor(tip.clubId) }} aria-hidden="true">{getInitials(tip.name)}</span>
                <div className="tow-tip-who">
                  <strong>{tip.name}</strong>
                  <small>{tip.slot} · {tip.club}</small>
                </div>
                <span className={`tow-tip-rating tow-rt-${tip.ratingTone}`}>{tip.ratingText}</span>
              </div>
              <div className="tow-tip-match">
                {tip.result && <span className={`tow-tip-res tow-tip-res-${tip.result}`}>{tip.result}</span>}
                <span className="tow-tip-sc">{tip.score}</span>
                <span className="tow-tip-op">{tip.opponentLine}</span>
                <span className="tow-tip-gw">{tip.gameweekLabel}</span>
              </div>
              <div className="tow-tip-main4">
                {tip.mainStats.map(stat => (
                  <div key={stat.label}>
                    <b>{stat.cards ? <CardValue cards={stat.cards} /> : stat.value}</b>
                    <small>{stat.label}</small>
                  </div>
                ))}
              </div>
              <div className="tow-tip-sub4">
                {tip.subStats.map(stat => (
                  <div key={stat.label}>
                    <b>{stat.value}</b>
                    <small>{stat.label}</small>
                  </div>
                ))}
              </div>
            </div>
          )}
        </div>
        <aside className="fantasy-card fantasy-side">
          <div className="fantasy-side-head"><h2>{sideTitle}</h2><span>{sideMeta}</span></div>
          <div className="fantasy-side-list">{data.picks.map(({ slot, player }) => {
            if (!player) return <div className="tow-unfilled" key={slot}><b>{slot}</b><span>Chưa có cầu thủ phù hợp</span></div>
            const isActive = activeSlot === slot
            const ratingCls = `tow-player-rating${isWorst ? ` tow-rt-${towRatingTone(player.rating, 'worst')}` : ''}`
            return <a
              className={`fantasy-side-pick tow-player-row tow-player-interactive${isActive ? ' tow-hl' : ''}`}
              key={slot}
              href={playerDetailHash(player.playerId, 2026, '#fantasy')}
              aria-describedby={isActive ? TOOLTIP_ID : undefined}
              onMouseEnter={() => handleMouseEnter(slot)}
              onMouseLeave={handleMouseLeave}
              onFocus={() => setActiveSlot(slot)}
              onBlur={() => setActiveSlot(null)}
              onClick={event => handlePlayerClick(event, slot)}
            >
              <PlayerAvatar player={player} small />
              <span className="fantasy-side-name"><strong>{player.name}</strong><small>{slot} · {player.club}</small></span>
              <b className={ratingCls}>{player.rating.toFixed(2)}</b>
            </a>
          })}</div>
          <p className="tow-rule">{ruleNote}</p>
        </aside>
      </div>}
    </>}
  </div>
}
