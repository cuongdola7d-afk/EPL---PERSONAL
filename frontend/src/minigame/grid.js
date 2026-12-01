import { nationalityLabel } from '../utils/nationality.js'

export const GRID_INFO_CACHE_KEY = 'prismaxi_grid_info_v1'
export const GRID_SHARE_URL = 'https://prismaxi.vercel.app/#minigame/grid'
export const GRID_RARE_THRESHOLD = 15

const SHORT_CLUB_MAP = [
  ['tottenham', 'Tottenham'],
  ['manchester united', 'Man United'],
  ['manchester city', 'Man City'],
  ['nottingham forest', 'Nottm Forest'],
  ['newcastle', 'Newcastle'],
  ['brighton', 'Brighton'],
  ['crystal palace', 'Crystal Palace'],
  ['aston villa', 'Aston Villa'],
  ['bournemouth', 'Bournemouth'],
  ['brentford', 'Brentford'],
  ['wolverhampton', 'Wolves'],
  ['west ham', 'West Ham'],
  ['ipswich', 'Ipswich'],
  ['leeds', 'Leeds'],
  ['coventry', 'Coventry'],
  ['hull', 'Hull City'],
  ['sunderland', 'Sunderland'],
  ['liverpool', 'Liverpool'],
  ['arsenal', 'Arsenal'],
  ['chelsea', 'Chelsea'],
  ['everton', 'Everton'],
  ['fulham', 'Fulham'],
]

const REGION_SUBTITLES = {
  SOUTH_AMERICA: 'Brazil, Argentina, Uruguay…',
  AFRICA: 'Nigeria, Senegal, Ma-rốc…',
  NORDIC: 'Na Uy, Thụy Điển, Đan Mạch…',
}

const WEEKDAYS_VI = ['Chủ Nhật', 'Thứ Hai', 'Thứ Ba', 'Thứ Tư', 'Thứ Năm', 'Thứ Sáu', 'Thứ Bảy']

export function foldText(value) {
  if (typeof value !== 'string') return ''
  return value
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'd')
    .toLowerCase()
    .trim()
}

export function shortClubName(name) {
  if (!name || typeof name !== 'string') return ''
  const lower = name.toLowerCase()
  const found = SHORT_CLUB_MAP.find(([key]) => lower.includes(key))
  if (found) return found[1]
  return name.replace(/\s+(FC|AFC)$/i, '').trim()
}

export function columnSubtitle(col) {
  if (!col) return ''
  if (col.type === 'REGION') {
    return REGION_SUBTITLES[col.code] ?? 'Khu vực'
  }
  return 'Quốc tịch'
}

export function shortLastName(fullName) {
  if (!fullName || typeof fullName !== 'string') return ''
  const parts = fullName.trim().split(/\s+/).filter(Boolean)
  if (parts.length <= 1) return parts[0] ?? ''
  return parts[parts.length - 1]
}

export function formatGridDateLabel(isoDate) {
  if (typeof isoDate !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(isoDate)) return ''
  const [y, m, d] = isoDate.split('-').map(Number)
  const utcDate = new Date(Date.UTC(y, m - 1, d))
  const wd = WEEKDAYS_VI[utcDate.getUTCDay()] ?? ''
  return `${wd} ${String(d).padStart(2, '0')}/${String(m).padStart(2, '0')}`
}

export function formatGridDayMonth(isoDate) {
  if (typeof isoDate !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(isoDate)) return ''
  const [, m, d] = isoDate.split('-')
  return `${d}/${m}`
}

/**
 * Filter autocomplete suggestions from full player roster.
 * - Requires >= 2 non-whitespace characters.
 * - Accent-insensitive, case-insensitive match on player name.
 * - Already-used players are sorted to the bottom of the list.
 * - Returns at most `limit` (default 6) players.
 */
export function filterGridSuggestions(players, query, usedPlayerIds = new Set(), limit = 6) {
  const q = foldText(query)
  if (q.length < 2 || !Array.isArray(players) || players.length === 0) return []
  const usedSet = usedPlayerIds instanceof Set ? usedPlayerIds : new Set(usedPlayerIds)

  const matches = []
  for (const player of players) {
    if (!player?.name) continue
    const folded = foldText(player.name)
    const idx = folded.indexOf(q)
    if (idx < 0) continue
    matches.push({
      player,
      used: usedSet.has(player.id),
      startsWith: idx === 0 ? 0 : 1,
      ovr: player.fc27Overall ?? 0,
    })
  }

  matches.sort((a, b) => {
    if (a.used !== b.used) return a.used ? 1 : -1
    if (a.startsWith !== b.startsWith) return a.startsWith - b.startsWith
    if (b.ovr !== a.ovr) return b.ovr - a.ovr
    return a.player.name.localeCompare(b.player.name)
  })

  return matches.slice(0, limit).map(entry => ({
    ...entry.player,
    used: entry.used,
  }))
}

/**
 * Build toast feedback for a guess result.
 * Returns { ok, reason, text, prefix?, nationality?, natLabel?, suffix? }
 */
export function buildGridToast({ result, player, rows = [], cols = [], existingCell = null }) {
  const playerName = player?.name || 'Cầu thủ'
  if (result?.correct) {
    const cellIdx = result.cellIndex ?? 0
    const row = rows[Math.floor(cellIdx / 3)]
    const col = cols[cellIdx % 3]
    const clubLabel = shortClubName(row?.name || '')
    const colLabel = col?.label || ''
    const pct = result.rarityPct ?? 100
    return {
      ok: true,
      reason: 'CORRECT',
      text: `Chính xác! ${playerName} vào ô ${clubLabel} × ${colLabel} · ${pct}% người chơi cũng chọn`,
    }
  }

  const reason = result?.reason || 'UNKNOWN'
  if (reason === 'NOT_IN_CLUBS') {
    return {
      ok: false,
      reason,
      text: `Sai: ${playerName} không đá cho CLB nào trong lưới`,
    }
  }
  if (reason === 'NATIONALITY_MISMATCH') {
    const rawNat = player?.nationality || ''
    const natVi = nationalityLabel(rawNat) || rawNat || 'không rõ'
    return {
      ok: false,
      reason,
      prefix: `Sai: ${playerName} là người `,
      nationality: rawNat,
      natLabel: natVi,
      suffix: ', không khớp cột nào',
      text: `Sai: ${playerName} là người ${natVi}, không khớp cột nào`,
    }
  }
  if (reason === 'CELL_TAKEN') {
    const cellIdx = result?.cellIndex ?? 0
    const row = rows[Math.floor(cellIdx / 3)]
    const col = cols[cellIdx % 3]
    const clubLabel = shortClubName(row?.name || '')
    const colLabel = col?.label || ''
    const occupant = existingCell?.name || 'một cầu thủ khác'
    return {
      ok: false,
      reason,
      text: `Ô ${clubLabel} × ${colLabel} đã có ${occupant}`,
    }
  }
  if (reason === 'ALREADY_USED') {
    return {
      ok: false,
      reason,
      text: `${playerName} đã được dùng rồi`,
    }
  }
  return {
    ok: false,
    reason,
    text: 'Không thể gửi lượt đoán. Vui lòng thử lại.',
  }
}

export function gridPopupTitle({ status, wrongCount = 0 }) {
  if (status === 'COMPLETED') {
    return wrongCount === 0 ? 'Hoàn hảo! 🎯' : 'Hoàn thành lưới! 🎉'
  }
  return 'Kết thúc ván'
}

export function buildGridShareText({ puzzleNumber, filledCells = [], wrongCount = 0, rarityScore = 0 }) {
  const byCell = new Map()
  for (const cell of filledCells) {
    byCell.set(cell.cellIndex, cell)
  }
  const rows = []
  for (let r = 0; r < 3; r++) {
    let line = ''
    for (let c = 0; c < 3; c++) {
      const cell = byCell.get(r * 3 + c)
      if (!cell) line += '⬛'
      else if ((cell.rarityPct ?? 100) < GRID_RARE_THRESHOLD) line += '🟨'
      else line += '🟩'
    }
    rows.push(line)
  }
  return [
    `prismaXI · Lưới cầu thủ #${puzzleNumber}`,
    `${filledCells.length}/9 · sai ${wrongCount} · độ hiếm ${rarityScore}`,
    ...rows,
    GRID_SHARE_URL,
  ].join('\n')
}

export function readGridInfoCache(storage = globalThis.localStorage) {
  try {
    const raw = storage?.getItem?.(GRID_INFO_CACHE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (!parsed || parsed.enabled !== true || typeof parsed.date !== 'string') return null
    return {
      enabled: true,
      puzzleNumber: Number.isSafeInteger(parsed.puzzleNumber) ? parsed.puzzleNumber : null,
      date: parsed.date,
    }
  } catch {
    return null
  }
}

export function writeGridInfoCache(data, storage = globalThis.localStorage) {
  try {
    if (!data || data.enabled !== true) return
    storage?.setItem?.(GRID_INFO_CACHE_KEY, JSON.stringify({
      enabled: true,
      puzzleNumber: data.puzzleNumber ?? null,
      date: data.date,
    }))
  } catch {
    // Ignore storage quota errors
  }
}

export function clearGridInfoCache(storage = globalThis.localStorage) {
  try {
    storage?.removeItem?.(GRID_INFO_CACHE_KEY)
  } catch {
    // Ignore
  }
}

export function isGridFeatureUnavailableStatus(status) {
  return status === 401 || status === 403 || status === 404
}

export function resolveGridHubState({ infoStatus, cachedInfo, infoData }) {
  if (infoStatus === 'disabled') return { mode: 'hidden', data: null }
  if (infoStatus === 'enabled' && infoData) return { mode: 'card', data: infoData }
  if (cachedInfo?.enabled) return { mode: 'card', data: cachedInfo }
  if (infoStatus === 'loading') return { mode: 'skeleton', data: null }
  return { mode: 'hidden', data: null }
}

export function gridHubSummary(account, gridState, infoData) {
  const num = gridState?.data?.puzzleNumber ?? infoData?.puzzleNumber
  const title = num ? `Lưới cầu thủ #${num}` : 'Lưới cầu thủ 3×3'
  if (!account) {
    return { title, statusText: 'Đăng nhập để chơi', statusDone: false, actionLabel: 'Chơi ngay' }
  }
  if (gridState?.loading) {
    return { title, statusText: 'Đang kiểm tra tiến trình…', statusDone: false, actionLabel: 'Vào chơi' }
  }
  const d = gridState?.data
  if (!d) {
    return { title, statusText: 'Chưa chơi', statusDone: false, actionLabel: 'Chơi ngay' }
  }
  if (d.status === 'COMPLETED') {
    return {
      title,
      statusText: `Hoàn thành 9/9 · độ hiếm ${d.rarityScore ?? 0}`,
      statusDone: true,
      actionLabel: 'Xem kết quả',
    }
  }
  if (d.status === 'GAVE_UP') {
    return {
      title,
      statusText: `Đã kết thúc · ${d.filledCells?.length ?? 0}/9 ô`,
      statusDone: true,
      actionLabel: 'Xem kết quả',
    }
  }
  if ((d.filledCells?.length ?? 0) > 0 || (d.guessCount ?? 0) > 0) {
    return {
      title,
      statusText: `Đang chơi · ${d.filledCells?.length ?? 0}/9 ô`,
      statusDone: false,
      actionLabel: 'Chơi tiếp',
    }
  }
  return { title, statusText: 'Chưa chơi', statusDone: false, actionLabel: 'Chơi ngay' }
}
