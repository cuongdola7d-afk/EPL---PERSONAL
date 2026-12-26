import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { fetchStandings } from '../api/standings.js'
import { fetchPlayers } from '../api/players.js'
import { fetchMatches } from '../api/matches.js'
import { useApiList } from '../hooks/useApiList.js'
import { useLiveScores } from '../hooks/useLiveScores.js'
import { clubDetailHash } from '../utils/clubRoute.js'
import { matchDetailHash } from '../utils/matchRoute.js'
import { playerDetailHash } from '../utils/playerRoute.js'
import { standingBand, ratingClass } from '../utils/clubView.js'
import { recentClubForm, playerLeaders, ratingMinimum, ratingCandidates } from '../utils/standingsView.js'
import { applyLiveToStandings, liveChipAriaLabel } from '../utils/standingsLive.js'
import { clubVisual } from '../utils/matchView.js'
import { getInitials } from '../utils/initials.js'
import { SEASONS } from '../utils/seasons.js'
import './StandingsPage.css'

const RESULTS = { W: 'Thắng', D: 'Hòa', L: 'Thua' }
const LIVE_MINUTE_TICK_MS = 30000

function DataState({ state, emptyMessage }) {
  if (state.status === 'loading') return <div className="st-loading" role="status" aria-label="Đang tải dữ liệu">
    {[0, 1, 2, 3].map(key => <div className="st-skeleton" key={key} />)}</div>
  if (state.status === 'error') return <div className="st-empty" role="alert"><strong>Không tải được dữ liệu</strong>
    <p>{state.error}</p><button type="button" onClick={state.reload}>Thử lại</button></div>
  if (!state.data.length) return <div className="st-empty"><strong>Chưa có dữ liệu</strong><p>{emptyMessage}</p></div>
  return null
}

function ClubsTable({ season }) {
  const isCurrentSeason = season === 2026
  const request = useCallback(signal => fetchStandings(signal, season), [season])
  const state = useApiList(request)
  const requestMatches = useCallback(
    signal => fetchMatches(isCurrentSeason ? { season } : { season, status: 'FINISHED' }, signal),
    [season, isCurrentSeason]
  )
  const matches = useApiList(requestMatches)
  const { liveByFixture } = useLiveScores(isCurrentSeason)
  const hasLiveEntries = isCurrentSeason && Object.keys(liveByFixture).length > 0
  const [nowMs, setNowMs] = useState(() => Date.now())

  useEffect(() => {
    if (!hasLiveEntries) return undefined
    setNowMs(Date.now())
    const timer = setInterval(() => setNowMs(Date.now()), LIVE_MINUTE_TICK_MS)
    return () => clearInterval(timer)
  }, [hasLiveEntries])

  const displayRows = useMemo(() => {
    if (!state.data.length) return []
    if (!isCurrentSeason || matches.status !== 'success') {
      return state.data.map(row => ({
        ...row,
        officialPosition: row.position,
        livePosition: row.position,
        rankDelta: 0,
        isLive: false,
        liveChip: null,
        pointsDelta: null,
        provisionalFormResult: null,
      }))
    }
    return applyLiveToStandings(state.data, matches.data, liveByFixture, { nowMs })
  }, [state.data, isCurrentSeason, matches.status, matches.data, liveByFixture, nowMs])

  return <>
    <div className="st-panel-heading"><div><h2>Bảng xếp hạng câu lạc bộ</h2><p>Premier League {SEASONS[season]}</p></div>
      <button className="st-refresh" type="button" disabled={state.status === 'loading' || matches.status === 'loading'}
        onClick={() => { state.reload(); matches.reload() }}>Làm mới</button></div>
    <DataState state={state} emptyMessage="Bảng xếp hạng sẽ có khi dữ liệu mùa giải được cập nhật." />
    {state.status === 'success' && displayRows.length > 0 && <>
      <div className="st-table-wrap"><table className="st-table"><caption className="sr-only">Bảng xếp hạng Premier League {SEASONS[season]}</caption>
        <thead><tr><th scope="col" className="st-left">#</th><th scope="col" className="st-left">Đội</th><th scope="col">Trận</th>
          <th scope="col" className="st-hide-small" title="Thắng">T</th><th scope="col" className="st-hide-small" title="Hòa">H</th><th scope="col" className="st-hide-small" title="Thua">B</th>
          <th scope="col" className="st-hide-small" title="Bàn thắng : bàn thua">BT:BB</th>
          <th scope="col"><span className="st-gd-full">Hiệu số</span><span className="st-gd-short">HS</span></th>
          <th scope="col" className="st-center st-col-form">5 trận gần nhất</th><th scope="col">Điểm</th></tr></thead>
        <tbody>{displayRows.map(row => {
          const visual = clubVisual(row.clubName)
          const officialForm = matches.status === 'success' ? recentClubForm(matches.data, row.clubId) : []
          const visibleOfficialForm = row.isLive && row.provisionalFormResult ? officialForm.slice(-4) : officialForm
          const bandClass = standingBand(row.position, season, displayRows.length)
          const rowClass = [bandClass, row.isLive ? 'st-row-live' : ''].filter(Boolean).join(' ')
          const chip = row.liveChip
          const chipTone = chip ? (chip.result === 'W' ? 'w' : chip.result === 'L' ? 'l' : 'd') : ''
          return <tr key={row.clubId} className={rowClass}>
            <td className="st-rank">
              <span>{row.position}</span>
              {row.rankDelta > 0 && <span className="st-move st-move-up" aria-label={`Tăng ${row.rankDelta} bậc`}>▲{row.rankDelta}</span>}
              {row.rankDelta < 0 && <span className="st-move st-move-down" aria-label={`Giảm ${-row.rankDelta} bậc`}>▼{-row.rankDelta}</span>}
            </td>
            <th scope="row" className="st-left">
              <div className="st-team-cell">
                <a className="st-team" href={clubDetailHash(row.clubId, { season })}>
                  <span className="st-crest" style={{ background: visual.color }} aria-hidden="true">{visual.code}</span>
                  <span className="st-team-name">{row.clubName}</span>
                  <abbr className="st-team-code" title={row.clubName}>{visual.code}</abbr>
                </a>
                {chip && <a
                  className={`st-live-chip st-live-chip-${chipTone}`}
                  href={matchDetailHash(chip.fixtureId, { season, week: chip.matchweek })}
                  aria-label={liveChipAriaLabel(chip)}
                >
                  {chip.homeCode} {chip.homeScore}–{chip.awayScore} {chip.awayCode}
                  {chip.minuteLabel && <em>{chip.minuteLabel}</em>}
                </a>}
              </div>
            </th>
            <td>{row.played}</td>
            <td className="st-hide-small">{row.won}</td>
            <td className="st-hide-small">{row.drawn}</td>
            <td className="st-hide-small">{row.lost}</td>
            <td className="st-hide-small">{row.goalsFor}:{row.goalsAgainst}</td>
            <td>{row.goalDifference > 0 ? '+' : ''}{row.goalDifference}</td>
            <td className="st-center st-col-form">
              <span className="st-form">
                {matches.status === 'success' && (visibleOfficialForm.length > 0 || (row.isLive && row.provisionalFormResult)) ? <>
                  {visibleOfficialForm.map(({ match, result }) =>
                    <span className={`st-result st-result-${result}`} key={match.id} title={`GW${match.matchweek}: ${RESULTS[result]}`} aria-label={`Vòng ${match.matchweek}: ${RESULTS[result]}`}>{result}</span>)}
                  {row.isLive && row.provisionalFormResult &&
                    <span className={`st-result st-result-ghost st-result-${row.provisionalFormResult}`} title={`Tạm tính: ${RESULTS[row.provisionalFormResult]}`} aria-label={`Đang đá tạm tính: ${RESULTS[row.provisionalFormResult]}`}>{row.provisionalFormResult}</span>}
                </> : <span title={matches.status === 'loading' ? 'Đang tải phong độ' : 'Chưa có dữ liệu phong độ'}>—</span>}
              </span>
            </td>
            <td className="st-points">
              <span className="st-pts-val">
                {row.points}
                {row.isLive && row.pointsDelta != null &&
                  <small className={`st-pts-add${row.pointsDelta === 0 ? ' st-pts-add-zero' : ''}`}>+{row.pointsDelta}</small>}
              </span>
            </td>
          </tr>
        })}</tbody></table></div>
      {matches.status === 'error' && <p className="st-note" role="alert">Không tải được phong độ. <button type="button" onClick={matches.reload}>Thử lại</button></p>}
    </>}
  </>
}

function LeaderCard({ title, unit, players, metric, season, state, emptyMessage }) {
  const leaders = playerLeaders(players, metric)
  return <section className="st-leader-card" aria-label={title}><div className="st-leader-heading"><h3>{title}</h3><span>{unit}</span></div>
    <DataState state={{ ...state, data: leaders }} emptyMessage={emptyMessage ?? 'Chưa có thống kê đã xác minh cho mục này.'} />
    {state.status === 'success' && leaders.map((player, index) => {
      const visual = clubVisual(player.club)
      return <a className="st-player-row" key={player.id} href={playerDetailHash(player.id, season, '#standings')}>
        <span className={`st-player-rank st-medal-${index}`}>{index + 1}</span><span className="st-avatar" style={{ background: visual.color }} aria-hidden="true">{getInitials(player.name)}</span>
        <div className="st-player-info"><span className="st-player-name">{player.name}</span><span className="st-player-club"><i style={{ background: visual.color }} />{player.club}</span></div>
        <strong className={metric === 'averageRating' ? `st-rating st-rating-${ratingClass(player[metric])}` : 'st-player-value'}>{metric === 'averageRating' ? player[metric].toFixed(2) : player[metric]}</strong>
      </a>
    })}</section>
}

function PlayersTable({ season }) {
  const request = useCallback(signal => fetchPlayers({}, signal, season), [season])
  const players = useApiList(request)
  const minimumRated = ratingMinimum(players.data)
  const ratedPlayers = ratingCandidates(players.data, minimumRated)
  let ratingEmptyMessage = 'Chưa có trận được chấm điểm.'
  if (season === 2024) ratingEmptyMessage = 'Chưa có điểm đánh giá cho mùa 2024/25.'
  else if (minimumRated === null) ratingEmptyMessage = 'Máy chủ chưa cung cấp điểm SofaScore.'
  return <>
    <div className="st-panel-heading"><div><h2>Bảng xếp hạng cầu thủ</h2><p>Premier League {SEASONS[season]}</p></div>
      <button className="st-refresh" type="button" disabled={players.status === 'loading'} onClick={players.reload}>Làm mới</button></div>
    <div className="st-leader-grid">
      <LeaderCard title="Vua phá lưới" unit="Bàn thắng" players={players.data} metric="goals" season={season} state={players} />
      <LeaderCard title="Kiến tạo" unit="Đường kiến tạo" players={players.data} metric="assists" season={season} state={players} />
      <LeaderCard title="Điểm SofaScore" unit="Trung bình" players={ratedPlayers} metric="averageRating" season={season} state={players}
        emptyMessage={ratingEmptyMessage} />
    </div><p className="st-note">{minimumRated > 0
      ? `Điểm SofaScore: trung bình các trận có điểm, tối thiểu ${minimumRated} trận.`
      : 'Điểm SofaScore: trung bình các trận có điểm.'}</p>
  </>
}

function StandingsPage({ season, tab, onTabChange }) {
  const tabRefs = useRef([])
  function handleTabKey(event, index) {
    const next = event.key === 'Home' ? 0 : event.key === 'End' ? 1 :
      ['ArrowLeft', 'ArrowRight'].includes(event.key) ? 1 - index : null
    if (next === null) return
    event.preventDefault()
    onTabChange(next === 0 ? 'clubs' : 'players')
    tabRefs.current[next]?.focus()
  }
  return <section className="standings-page" id="directory" aria-labelledby="standings-heading"><div className="st-wrap">
    <header className="st-hero"><svg className="st-hero-art" viewBox="0 0 200 200" fill="none" stroke="currentColor" strokeWidth="3" aria-hidden="true">
      <circle cx="100" cy="100" r="80" /><circle cx="100" cy="100" r="46" /><circle cx="100" cy="100" r="6" fill="currentColor" /><path d="M100 20v160" /></svg>
      <h1 id="standings-heading">Bảng xếp hạng</h1><p>Câu lạc bộ và cầu thủ xuất sắc nhất mùa {SEASONS[season]}</p></header>
    <div className="st-tabs" role="tablist" aria-label="Loại bảng xếp hạng">{[['clubs', 'Câu lạc bộ'], ['players', 'Cầu thủ']].map(([key, label], index) =>
      <button type="button" role="tab" key={key} id={`st-tab-${key}`} aria-controls={`st-panel-${key}`} aria-selected={tab === key} tabIndex={tab === key ? 0 : -1}
        ref={element => { tabRefs.current[index] = element }} onKeyDown={event => handleTabKey(event, index)} onClick={() => onTabChange(key)}>{label}</button>)}</div>
    <section className="st-panel" role="tabpanel" id={`st-panel-${tab}`} aria-labelledby={`st-tab-${tab}`} tabIndex={0}>
      {tab === 'clubs' ? <ClubsTable season={season} /> : <PlayersTable season={season} />}</section>
    <p className="st-attribution">Lịch và kết quả: <a href="https://www.football-data.org/" target="_blank" rel="noreferrer">football-data.org</a>.</p>
  </div></section>
}

export default StandingsPage
