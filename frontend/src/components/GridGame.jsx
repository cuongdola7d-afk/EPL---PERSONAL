import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import FlagIcon from './FlagIcon.jsx'
import {
  fetchGridStats,
  fetchGridToday,
  giveUpGrid,
  submitGridGuess,
} from '../api/grid.js'
import { fetchPlayers } from '../api/players.js'
import {
  GRID_RARE_THRESHOLD,
  buildGridShareText,
  buildGridToast,
  columnSubtitle,
  filterGridSuggestions,
  formatGridDateLabel,
  formatGridDayMonth,
  gridPopupTitle,
  shortClubName,
  shortLastName,
} from '../minigame/grid.js'
import { getInitials } from '../utils/initials.js'
import { clubVisual } from '../utils/matchView.js'
import { Countdown, ErrorBox, Loading, LoginGate } from './MinigamePage.jsx'
import './GridGame.css'

async function copyToClipboard(text) {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text)
    return
  }
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.position = 'fixed'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  document.execCommand('copy')
  document.body.removeChild(area)
}

function RegionIcon({ code, label }) {
  return (
    <span className="gr-region-icon" role="img" title={label} aria-label={label}>
      {code === 'SOUTH_AMERICA' && (
        <svg viewBox="0 0 60 40" aria-hidden="true">
          <rect width="60" height="40" fill="#123a44" />
          <path
            d="M24 4c8-1 14 3 17 8 2 4 0 7 3 10-2 6-7 8-10 14-3 2-5 1-5-2 1-5-4-8-5-13-2-4-5-6-4-10 1-4 2-6 4-7z"
            fill="#3fe0b0"
          />
        </svg>
      )}
      {code === 'AFRICA' && (
        <svg viewBox="0 0 60 40" aria-hidden="true">
          <rect width="60" height="40" fill="#1e3528" />
          <path
            d="M20 7c6-2 14-1 19 3 2 2 5 5 5 8-1 3-4 4-5 7-1 4-2 8-5 11-2 2-5 1-6-1-1-4-2-7-4-10-3-2-7-3-8-7-1-4 1-9 4-11z"
            fill="#f6c454"
          />
          <ellipse cx="44" cy="29" rx="1.6" ry="3.2" transform="rotate(14 44 29)" fill="#f6c454" />
        </svg>
      )}
      {code === 'NORDIC' && (
        <svg viewBox="0 0 60 40" aria-hidden="true">
          <rect width="60" height="40" fill="#142d47" />
          <path
            d="M19 28c1-7 5-15 11-20 4-3 9-2 11 1 1 3-1 7-2 11 2 2 4 5 2 8-2 2-5 1-6-2-1-3-1-6-3-7-2 2-3 6-4 10-2 3-7 3-9-1z"
            fill="#7cc4fa"
          />
          <circle cx="14" cy="14" r="3" fill="#7cc4fa" opacity="0.85" />
          <circle cx="29" cy="31" r="2.6" fill="#7cc4fa" />
        </svg>
      )}
    </span>
  )
}

function ColumnHeader({ col }) {
  return (
    <div className="gr-colh">
      {col.type === 'REGION' ? (
        <RegionIcon code={col.code} label={col.label} />
      ) : (
        <FlagIcon nationality={col.code} size="lg" />
      )}
      <b>{col.label}</b>
      <small>{columnSubtitle(col)}</small>
    </div>
  )
}

function GridResultPopup({ data, onClose, onShare, onExpire }) {
  const filledMap = useMemo(() => {
    const map = new Map()
    for (const c of data.filledCells ?? []) map.set(c.cellIndex, c)
    return map
  }, [data.filledCells])

  const filledCount = data.filledCells?.length ?? 0
  const isCompleted = data.status === 'COMPLETED'
  const title = gridPopupTitle({ status: data.status, wrongCount: data.wrongCount })
  const dayMonth = formatGridDayMonth(data.date)
  const rarest = data.rarestPick
  const rarestRow = rarest ? data.rows[Math.floor(rarest.cellIndex / 3)] : null
  const rarestColor = rarestRow ? clubVisual(rarestRow.name).color : '#3fe0b0'

  useEffect(() => {
    const onKey = e => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  return (
    <div
      className="gr-rm"
      role="dialog"
      aria-modal="true"
      aria-labelledby="gr-popup-title"
      onClick={e => { if (e.target === e.currentTarget) onClose() }}
    >
      <div className="gr-rbox">
        <div className="gr-glow" aria-hidden="true" />
        <button type="button" className="gr-x" onClick={onClose} aria-label="Đóng">×</button>

        <div className="gr-rtop">
          <img src="/prismaxi-logo.svg" alt="prismaXI" className="gr-rlogo" />
          <div className="gr-rlbl">Lưới cầu thủ #{data.puzzleNumber} · {dayMonth}</div>
          <h3 id="gr-popup-title">{title}</h3>
          <p>{isCompleted ? 'Bạn đã điền đủ 9 ô.' : `Bạn điền được ${filledCount}/9 ô.`}</p>
        </div>

        <div className="gr-rstats">
          <div>
            <b>{filledCount}/9</b>
            <small>Ô đã điền</small>
          </div>
          <div>
            <b style={{ color: data.wrongCount ? 'var(--gr-bad)' : 'var(--gr-accent)' }}>{data.wrongCount}</b>
            <small>Đoán sai</small>
          </div>
          <div>
            <b style={{ color: 'var(--gr-gold)' }}>{data.rarityScore ?? 0}</b>
            <small
              className="gr-tip-label"
              title="Cộng % người chọn trùng ở mỗi ô (ô trống +100). Càng thấp càng hiếm."
            >
              Độ hiếm ⓘ
            </small>
          </div>
        </div>

        <div className="gr-rgrid" aria-label="Tóm tắt lưới kết quả">
          {Array.from({ length: 9 }, (_, idx) => {
            const cell = filledMap.get(idx)
            if (!cell) {
              return <div key={idx} className="gr-remp">—</div>
            }
            const row = data.rows[Math.floor(idx / 3)]
            const col = clubVisual(row?.name || '').color
            const rare = (cell.rarityPct ?? 100) < GRID_RARE_THRESHOLD
            return (
              <div
                key={idx}
                className={rare ? 'gr-rrare' : ''}
                style={{ background: `linear-gradient(160deg, ${col}, ${col}99)` }}
              >
                <span className="gr-rno">{cell.shirtNumber ?? '•'}</span>
                <span className="gr-rnm">{shortLastName(cell.name)}</span>
                <span className="gr-rpc">{cell.rarityPct}%</span>
              </div>
            )
          })}
        </div>

        {rarest && (
          <div className="gr-rbest">
            <span className="gr-av" style={{ background: rarestColor }}>{getInitials(rarest.name)}</span>
            <span>
              Lựa chọn hiếm nhất: <b>{rarest.name}</b> — chỉ {rarest.rarityPct}% người chơi chọn
            </span>
          </div>
        )}

        <div className="gr-ract">
          <button type="button" className="gr-btn" onClick={onClose}>Xem lưới</button>
          <button type="button" className="gr-btn gr-btn-pri" onClick={onShare}>Chia sẻ kết quả</button>
        </div>

        <div className="gr-rfoot">
          Lưới mới sau <Countdown source={{ serverTime: data.serverTime, nextDailyAt: data.nextAt }} onExpire={onExpire} />
        </div>
      </div>
    </div>
  )
}

export default function GridGame({ account, authLoading, authError, gridInfo, onRetryInfo }) {
  const [data, setData] = useState(null)
  const [stats, setStats] = useState(null)
  const [roster, setRoster] = useState([])
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [reloadTick, setReloadTick] = useState(0)

  const [query, setQuery] = useState('')
  const [activeIdx, setActiveIdx] = useState(0)
  const [sugOpen, setSugOpen] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [confirmGiveUp, setConfirmGiveUp] = useState(false)
  const [givingUp, setGivingUp] = useState(false)

  const [popupOpen, setPopupOpen] = useState(false)
  const [hitCell, setHitCell] = useState(-1)
  const [shaking, setShaking] = useState(false)
  const [toast, setToast] = useState({ open: false, ok: false, content: null })

  const inputRef = useRef(null)
  const toastTimerRef = useRef(null)
  const hitTimerRef = useRef(null)
  const shakeTimerRef = useRef(null)
  const autoOpenedPuzzleRef = useRef(null)

  const showToast = useCallback((content, ok = false) => {
    clearTimeout(toastTimerRef.current)
    setToast({ open: true, ok, content })
    toastTimerRef.current = setTimeout(() => {
      setToast(prev => ({ ...prev, open: false }))
    }, 2600)
  }, [])

  useEffect(() => () => {
    clearTimeout(toastTimerRef.current)
    clearTimeout(hitTimerRef.current)
    clearTimeout(shakeTimerRef.current)
  }, [])

  const triggerShake = useCallback(() => {
    setShaking(false)
    clearTimeout(shakeTimerRef.current)
    requestAnimationFrame(() => {
      setShaking(true)
      shakeTimerRef.current = setTimeout(() => setShaking(false), 380)
    })
  }, [])

  const triggerHit = useCallback(cellIndex => {
    clearTimeout(hitTimerRef.current)
    setHitCell(cellIndex)
    hitTimerRef.current = setTimeout(() => setHitCell(-1), 1000)
  }, [])

  // Load full 2026 player roster for autocomplete
  useEffect(() => {
    const controller = new AbortController()
    fetchPlayers({}, controller.signal, 2026)
      .then(list => {
        if (!controller.signal.aborted) setRoster(list)
      })
      .catch(() => {})
    return () => controller.abort()
  }, [])

  // Load today's puzzle + play state + personal stats when logged in & enabled
  const infoStatus = gridInfo?.status ?? 'loading'
  useEffect(() => {
    if (!account?.id || infoStatus !== 'enabled') {
      setData(null)
      setStats(null)
      setError('')
      setLoading(false)
      return undefined
    }
    const controller = new AbortController()
    setLoading(true)
    setError('')
    Promise.all([
      fetchGridToday(account.id, controller.signal),
      fetchGridStats(account.id, controller.signal).catch(() => null),
    ])
      .then(([todayData, statsData]) => {
        if (controller.signal.aborted) return
        setData(todayData)
        if (statsData) setStats(statsData)
        setLoading(false)
        setConfirmGiveUp(false)
        const key = `${todayData.puzzleNumber}:${todayData.date}`
        if (todayData.status !== 'IN_PROGRESS' && autoOpenedPuzzleRef.current !== key) {
          autoOpenedPuzzleRef.current = key
          setPopupOpen(true)
        }
      })
      .catch(failure => {
        if (controller.signal.aborted) return
        setError(failure.message || 'Không tải được Lưới cầu thủ hôm nay.')
        setLoading(false)
      })
    return () => controller.abort()
  }, [account?.id, infoStatus, reloadTick])

  const filledMap = useMemo(() => {
    const map = new Map()
    for (const c of data?.filledCells ?? []) map.set(c.cellIndex, c)
    return map
  }, [data?.filledCells])

  const summaryMap = useMemo(() => {
    const map = new Map()
    for (const s of data?.cellSummaries ?? []) map.set(s.cellIndex, s)
    return map
  }, [data?.cellSummaries])

  const usedPlayerIds = useMemo(() => {
    const set = new Set()
    for (const c of data?.filledCells ?? []) set.add(c.playerId)
    return set
  }, [data?.filledCells])

  const suggestions = useMemo(
    () => filterGridSuggestions(roster, query, usedPlayerIds, 6),
    [roster, query, usedPlayerIds]
  )

  useEffect(() => {
    setActiveIdx(0)
  }, [query])

  const refreshStats = useCallback(() => {
    if (!account?.id) return
    fetchGridStats(account.id).then(setStats).catch(() => {})
  }, [account?.id])

  const handleSelectPlayer = useCallback(async player => {
    if (!player || !data || data.status !== 'IN_PROGRESS' || submitting) return
    setQuery('')
    setSugOpen(false)
    setActiveIdx(0)
    setConfirmGiveUp(false)

    // Client-side fast check for ALREADY_USED to feel instant while still keeping server authority
    if (usedPlayerIds.has(player.id)) {
      const msg = buildGridToast({
        result: { correct: false, reason: 'ALREADY_USED' },
        player,
        rows: data.rows,
        cols: data.cols,
      })
      showToast(msg, false)
      inputRef.current?.focus()
      return
    }

    setSubmitting(true)
    try {
      const res = await submitGridGuess(account.id, player.id)
      const prevCell = res.cellIndex != null ? filledMap.get(res.cellIndex) : null
      setData(res.today)

      const toastData = buildGridToast({
        result: res,
        player,
        rows: res.today.rows,
        cols: res.today.cols,
        existingCell: prevCell,
      })
      showToast(toastData, res.correct)

      if (res.correct && res.cellIndex != null) {
        triggerHit(res.cellIndex)
      } else if (res.reason !== 'ALREADY_USED') {
        triggerShake()
      }

      if (res.today.status !== 'IN_PROGRESS') {
        autoOpenedPuzzleRef.current = `${res.today.puzzleNumber}:${res.today.date}`
        refreshStats()
        setTimeout(() => setPopupOpen(true), 520)
      }
    } catch (failure) {
      showToast({ text: failure.message || 'Không gửi được lượt đoán.' }, false)
    } finally {
      setSubmitting(false)
      if (data.status === 'IN_PROGRESS') {
        requestAnimationFrame(() => inputRef.current?.focus())
      }
    }
  }, [account?.id, data, filledMap, refreshStats, showToast, submitting, triggerHit, triggerShake, usedPlayerIds])

  const handleGiveUp = useCallback(async () => {
    if (!account?.id || !data || data.status !== 'IN_PROGRESS' || givingUp) return
    setGivingUp(true)
    try {
      const updated = await giveUpGrid(account.id)
      setData(updated)
      setConfirmGiveUp(false)
      autoOpenedPuzzleRef.current = `${updated.puzzleNumber}:${updated.date}`
      setPopupOpen(true)
      refreshStats()
    } catch (failure) {
      showToast({ text: failure.message || 'Không thể kết thúc ván.' }, false)
    } finally {
      setGivingUp(false)
    }
  }, [account?.id, data, givingUp, refreshStats, showToast])

  const handleShare = useCallback(async () => {
    if (!data) return
    const text = buildGridShareText({
      puzzleNumber: data.puzzleNumber,
      filledCells: data.filledCells,
      wrongCount: data.wrongCount,
      rarityScore: data.rarityScore ?? 0,
    })
    try {
      await copyToClipboard(text)
      showToast({ text: 'Đã sao chép kết quả kèm link' }, true)
    } catch {
      showToast({ text: 'Không thể sao chép. Vui lòng thử lại.' }, false)
    }
  }, [data, showToast])

  const handleExpire = useCallback(() => {
    autoOpenedPuzzleRef.current = null
    setPopupOpen(false)
    setReloadTick(v => v + 1)
    onRetryInfo?.()
  }, [onRetryInfo])

  const handleKeyDown = e => {
    if (e.key === 'Escape') {
      setSugOpen(false)
      return
    }
    if (e.key === 'ArrowDown') {
      if (suggestions.length > 0) {
        e.preventDefault()
        setSugOpen(true)
        setActiveIdx(i => Math.min(suggestions.length - 1, i + 1))
      }
      return
    }
    if (e.key === 'ArrowUp') {
      if (suggestions.length > 0) {
        e.preventDefault()
        setSugOpen(true)
        setActiveIdx(i => Math.max(0, i - 1))
      }
      return
    }
    if (e.key === 'Enter') {
      e.preventDefault()
      if (suggestions.length > 0 && suggestions[activeIdx]) {
        handleSelectPlayer(suggestions[activeIdx])
      } else if (query.trim().length > 0) {
        showToast({ text: 'Không tìm thấy cầu thủ này' }, false)
      }
    }
  }

  if (infoStatus === 'disabled') {
    return (
      <div className="gr-wrap">
        <div className="mg-game-heading">
          <a className="mg-back" href="#minigame">← Minigame</a>
          <div className="mg-heading-copy"><h1>Lưới cầu thủ 3×3</h1></div>
        </div>
        <div className="mg-panel mg-empty">
          <h2>Tính năng chưa được bật</h2>
          <p>Lưới cầu thủ 3×3 hiện đang tắt trên môi trường này.</p>
          <a className="mg-primary" href="#minigame">Về trang Minigame</a>
        </div>
      </div>
    )
  }

  if (infoStatus === 'error' && !data) {
    return (
      <div className="gr-wrap">
        <div className="mg-game-heading">
          <a className="mg-back" href="#minigame">← Minigame</a>
          <div className="mg-heading-copy"><h1>Lưới cầu thủ 3×3</h1></div>
        </div>
        <ErrorBox message={gridInfo?.error || 'Không tải được thông tin Lưới cầu thủ.'} onRetry={onRetryInfo} />
      </div>
    )
  }

  if (!account) {
    return (
      <div className="gr-wrap">
        <div className="mg-game-heading">
          <a className="mg-back" href="#minigame">← Minigame</a>
          <div className="mg-heading-copy"><h1>Lưới cầu thủ 3×3</h1></div>
        </div>
        <LoginGate authLoading={authLoading} authError={authError} />
      </div>
    )
  }

  const isFinished = data && data.status !== 'IN_PROGRESS'
  const filledCount = data?.filledCells?.length ?? 0

  return (
    <div className="gr-wrap">
      <div className="gr-nav-row">
        <a className="mg-back" href="#minigame">← Minigame</a>
      </div>

      {loading && !data ? (
        <Loading />
      ) : error && !data ? (
        <ErrorBox message={error} onRetry={() => setReloadTick(v => v + 1)} />
      ) : data && (
        <>
          <section className="gr-game" aria-label="Lưới cầu thủ 3×3">
            <div className="gr-head">
              <div>
                <h1>Lưới cầu thủ #{data.puzzleNumber}</h1>
                <small>{formatGridDateLabel(data.date)} · lưới mới lúc 00:00</small>
              </div>
              <div className="gr-counters">
                <div className="gr-ctr">
                  <b>{filledCount}/9</b>
                  <small>Đã điền</small>
                </div>
                <div className="gr-ctr">
                  <b>{data.guessCount}</b>
                  <small>Lượt đoán</small>
                </div>
                <div className="gr-ctr">
                  <b className="gr-bad">{data.wrongCount}</b>
                  <small>Đoán sai</small>
                </div>
              </div>
            </div>

            <div className={`gr-board${shaking ? ' gr-shake' : ''}`} role="grid" aria-label="Bảng lưới 3×3">
              <div className="gr-corner">
                <img src="/prismaxi-logo.svg" alt="prismaXI" className="gr-logo" />
              </div>
              {data.cols.map(col => (
                <ColumnHeader key={`${col.type}:${col.code}`} col={col} />
              ))}

              {data.rows.map((row, ri) => {
                const vis = clubVisual(row.name)
                return (
                  <div key={row.id} className="gr-row-fragment">
                    <div className="gr-rowh">
                      <span className="gr-crest" style={{ background: vis.color }}>{row.code || vis.code}</span>
                      <b>{shortClubName(row.name)}</b>
                    </div>
                    {data.cols.map((col, ci) => {
                      const idx = ri * 3 + ci
                      const filled = filledMap.get(idx)
                      if (filled) {
                        const isHit = hitCell === idx
                        return (
                          <div
                            key={idx}
                            className={`gr-cell gr-filled${isHit ? ' gr-pop gr-hit' : ''}`}
                            style={{ background: `linear-gradient(160deg, ${vis.color}, ${vis.color}aa)` }}
                          >
                            <span className="gr-rar" title="Tỉ lệ người chơi chọn cầu thủ này">
                              {filled.rarityPct}%
                            </span>
                            <span className="gr-no">{filled.shirtNumber ?? '•'}</span>
                            <span className="gr-pn">{filled.name}</span>
                          </div>
                        )
                      }
                      if (isFinished) {
                        const sum = summaryMap.get(idx)
                        return (
                          <div key={idx} className="gr-cell gr-missed">
                            <span>
                              {sum ? (
                                <>
                                  {sum.answerCount} đáp án đúng
                                  {sum.samplePlayer?.name && (
                                    <>
                                      <br />
                                      {sum.answerCount === 1 ? sum.samplePlayer.name : `vd: ${sum.samplePlayer.name}`}
                                    </>
                                  )}
                                </>
                              ) : '—'}
                            </span>
                          </div>
                        )
                      }
                      return <div key={idx} className="gr-cell" />
                    })}
                  </div>
                )
              })}
            </div>

            {!isFinished && (
              <div className="gr-answer">
                {sugOpen && suggestions.length > 0 && (
                  <div className="gr-sug" role="listbox" aria-label="Gợi ý cầu thủ">
                    {suggestions.map((p, idx) => {
                      const pVis = clubVisual(p.club || '')
                      return (
                        <div
                          key={p.id}
                          role="option"
                          aria-selected={idx === activeIdx}
                          className={`gr-sug-item${p.used ? ' gr-used' : ''}${idx === activeIdx ? ' gr-act' : ''}`}
                          onMouseDown={e => {
                            e.preventDefault()
                            handleSelectPlayer(p)
                          }}
                        >
                          <span className="gr-av" style={{ background: pVis.color }}>{getInitials(p.name)}</span>
                          <span className="gr-nm">
                            {p.name}
                            <small>
                              {pVis.code}
                              {p.shirtNumber != null ? ` · #${p.shirtNumber}` : ''}
                              {p.used ? ' · đã dùng' : ''}
                            </small>
                          </span>
                          {p.nationality && <FlagIcon nationality={p.nationality} size="sm" />}
                        </div>
                      )
                    })}
                  </div>
                )}

                <input
                  ref={inputRef}
                  type="text"
                  value={query}
                  disabled={submitting}
                  placeholder={submitting ? 'Đang kiểm tra…' : 'Gõ tên cầu thủ rồi Enter…'}
                  autoComplete="off"
                  aria-label="Gõ tên cầu thủ"
                  onFocus={() => { if (query.trim().length >= 2) setSugOpen(true) }}
                  onBlur={() => setTimeout(() => setSugOpen(false), 140)}
                  onChange={e => {
                    setQuery(e.target.value)
                    setSugOpen(e.target.value.trim().length >= 2)
                  }}
                  onKeyDown={handleKeyDown}
                />
                <svg
                  className="gr-ic"
                  viewBox="0 0 24 24"
                  width="18"
                  height="18"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2.2"
                  strokeLinecap="round"
                  aria-hidden="true"
                >
                  <circle cx="11" cy="11" r="7" />
                  <path d="m20 20-3.5-3.5" />
                </svg>
              </div>
            )}

            <div className="gr-actions">
              {!isFinished ? (
                confirmGiveUp ? (
                  <div className="gr-confirm-bar">
                    <span>Bỏ cuộc và xem toàn bộ đáp án hôm nay?</span>
                    <div className="gr-confirm-btns">
                      <button
                        type="button"
                        className="gr-btn gr-btn-danger"
                        disabled={givingUp}
                        onClick={handleGiveUp}
                      >
                        {givingUp ? 'Đang kết thúc…' : 'Xác nhận bỏ cuộc'}
                      </button>
                      <button
                        type="button"
                        className="gr-btn"
                        disabled={givingUp}
                        onClick={() => setConfirmGiveUp(false)}
                      >
                        Chơi tiếp
                      </button>
                    </div>
                  </div>
                ) : (
                  <button
                    type="button"
                    className="gr-btn"
                    disabled={submitting}
                    onClick={() => setConfirmGiveUp(true)}
                  >
                    Bỏ cuộc · xem đáp án
                  </button>
                )
              ) : (
                <button
                  type="button"
                  className="gr-btn gr-btn-pri"
                  onClick={() => setPopupOpen(true)}
                >
                  Xem kết quả
                </button>
              )}
            </div>
          </section>

          {stats && (
            <section className="gr-stats" aria-label="Thống kê cá nhân Lưới cầu thủ">
              <div className="gr-stat-item">
                <b>{stats.gamesPlayed}</b>
                <span>Số ván</span>
              </div>
              <div className="gr-stat-item">
                <b>{stats.completedGames}</b>
                <span>Hoàn thành 9/9</span>
              </div>
              <div className="gr-stat-item">
                <b>{stats.perfectGames}</b>
                <span>Không sai</span>
              </div>
              <div className="gr-stat-item">
                <b>{stats.bestRarityScore ?? '—'}</b>
                <span>Độ hiếm tốt nhất</span>
              </div>
            </section>
          )}

          {popupOpen && isFinished && (
            <GridResultPopup
              data={data}
              onClose={() => setPopupOpen(false)}
              onShare={handleShare}
              onExpire={handleExpire}
            />
          )}
        </>
      )}

      <div className={`gr-toast${toast.open ? ' gr-toast-on' : ''}${toast.ok ? ' gr-toast-ok' : ''}`} role="status" aria-live="polite">
        {toast.content?.reason === 'NATIONALITY_MISMATCH' ? (
          <span className="gr-toast-inline">
            {toast.content.prefix}
            {toast.content.nationality && <FlagIcon nationality={toast.content.nationality} size="sm" />}
            {' '}{toast.content.natLabel}{toast.content.suffix}
          </span>
        ) : (
          toast.content?.text || ''
        )}
      </div>
    </div>
  )
}
