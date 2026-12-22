// Pure helpers for "Fan chấm điểm": no React, no DOM, so node --test can cover them.

export const SCORE_VALUES = Array.from({ length: 19 }, (_, index) => 1 + index * 0.5)

// Điểm: dưới 5 đỏ, từ 5 cam, từ 7 xanh lá, từ 9 xanh dương (same scale as the mockup).
export function scoreTone(value) {
  if (value == null || !Number.isFinite(value)) return null
  return value >= 9 ? '#6fb1ff' : value >= 7 ? '#5fe0b0' : value >= 5 ? '#ffb561' : '#ff8a80'
}

export function isValidScore(value) {
  return typeof value === 'number' && value >= 1 && value <= 10 && Number.isInteger(value * 2)
}

/** "8" for whole numbers, "7.5" otherwise: how a voter's own mark is shown. */
export function formatMark(value) {
  return Number.isInteger(value) ? String(value) : value.toFixed(1)
}

/** Signed difference with a real minus sign, one decimal: "+1.2", "−0.8", "0.0". */
export function formatGap(gap) {
  const sign = gap > 0.04 ? '+' : gap < -0.04 ? '−' : ''
  return sign + Math.abs(gap).toFixed(1)
}

export function mean(values) {
  return values.length ? values.reduce((sum, value) => sum + value, 0) / values.length : null
}

/** Keyboard: 1–9, 0 = 10, Shift + digit = .5 (not for 10). */
export function keyToScore({ code, shiftKey }) {
  const match = /^(?:Digit|Numpad)([0-9])$/.exec(code ?? '')
  if (!match) return null
  const value = Number(match[1]) || 10
  return shiftKey && value < 10 ? value + 0.5 : value
}

/** Next player without a score, cycling forward from the current one; current if all are scored. */
export function nextUnrated(order, scores, current) {
  const start = Math.max(0, order.indexOf(current))
  for (let step = 1; step <= order.length; step++) {
    const candidate = order[(start + step) % order.length]
    if (scores[candidate] == null) return candidate
  }
  return current
}

export function gapLabel(gap) {
  const size = Math.abs(gap)
  if (size < 0.5) return 'Đồng ý'
  const side = gap < 0 ? 'khắt khe' : 'ưu ái'
  if (size < 1.5) return `Hơi ${side}`
  if (size < 3) return side[0].toUpperCase() + side.slice(1)
  return `Quá ${side}`
}

/** Card caption from playerEventSummary: a single card reads "Thẻ vàng", a number only from 2 up. */
export function eventCaption(summary) {
  const text = (summary ?? '').split(', ').filter(Boolean)
    .map(part => part.replace(/^1 (thẻ (?:vàng|đỏ))$/, '$1')).join(', ')
  return text ? text[0].toUpperCase() + text.slice(1) : ''
}

export function judgeTitle(difference) {
  if (difference == null) return null
  if (difference <= -1) return 'Giám khảo khó tính'
  if (difference >= 1) return 'Giám khảo dễ tính'
  return 'Giám khảo công tâm'
}

/**
 * Result of one locked ballot.
 * mine: [{ playerId, score }] in display order; fan/sofa: Map playerId -> number (missing = no value).
 * Averages of fan and SofaScore only use players the voter rated and that side has a value for.
 * The comparison base is SofaScore when any rated player has a rating, otherwise the community (fan) average.
 */
export function ballotSummary(mine, fan, sofa, names = new Map()) {
  if (!mine.length) return null
  const myAverage = mean(mine.map(item => item.score))
  const withValue = source => mine.filter(item => source.has(item.playerId))
  const fanRated = withValue(fan)
  const sofaRated = withValue(sofa)
  const fanAverage = fanRated.length ? mean(fanRated.map(item => fan.get(item.playerId))) : null
  const sofaAverage = sofaRated.length ? mean(sofaRated.map(item => sofa.get(item.playerId))) : null
  const base = sofaRated.length ? 'sofa' : fanRated.length ? 'fan' : null
  const baseMap = base === 'sofa' ? sofa : fan
  const group = base === 'sofa' ? sofaRated : base === 'fan' ? fanRated : []
  const difference = base ? mean(group.map(item => item.score)) - mean(group.map(item => baseMap.get(item.playerId))) : null
  const byScore = [...mine].sort((a, b) => b.score - a.score)
  const rows = group.map(item => {
    const other = baseMap.get(item.playerId)
    const gap = item.score - other
    return { playerId: item.playerId, score: item.score, base: other, gap, label: gapLabel(gap), fan: fan.get(item.playerId) ?? null }
  }).sort((a, b) => Math.abs(b.gap) - Math.abs(a.gap) ||
    (names.get(a.playerId) ?? '').localeCompare(names.get(b.playerId) ?? '', 'vi') || a.playerId - b.playerId)
  return {
    myAverage,
    fanAverage,
    sofaAverage,
    base,
    title: judgeTitle(difference),
    best: byScore[0],
    worst: byScore.at(-1),
    rows,
  }
}

// ---- colour contrast (WCAG 2.x) ----

function channel(value) {
  const c = value / 255
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
}

function parseHex(hex) {
  const value = /^#?([0-9a-f]{6})$/i.exec(hex)?.[1]
  if (!value) return null
  return [0, 2, 4].map(index => parseInt(value.slice(index, index + 2), 16))
}

function toHex(rgb) {
  return `#${rgb.map(part => Math.round(part).toString(16).padStart(2, '0')).join('')}`
}

export function luminance(hex) {
  const rgb = parseHex(hex)
  if (!rgb) return null
  const [r, g, b] = rgb.map(channel)
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

export function contrastRatio(first, second) {
  const a = luminance(first), b = luminance(second)
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)
}

export const DARK_INK = '#10201c'
export const LIGHT_INK = '#ffffff'

/**
 * Text colour on a club colour, at least 4.5:1. Light colours get dark text. When neither white nor
 * dark text reaches 4.5:1, the background is darkened just enough for white text.
 */
export function clubInk(hex) {
  const rgb = parseHex(hex) ?? parseHex('#487783')
  const background = toHex(rgb)
  const onLight = contrastRatio(background, DARK_INK), onDark = contrastRatio(background, LIGHT_INK)
  if (onDark >= 4.5 || onLight >= 4.5) {
    return { background, color: onDark >= onLight ? LIGHT_INK : DARK_INK }
  }
  for (let factor = 0.97; factor > 0; factor -= 0.03) {
    const darker = toHex(rgb.map(part => part * factor))
    if (contrastRatio(darker, LIGHT_INK) >= 4.5) return { background: darker, color: LIGHT_INK }
  }
  return { background: '#000000', color: LIGHT_INK }
}

// ---- unsaved scores ----

export function draftKey(fixtureId, clubId) {
  return `prismaxi-fan-draft:${fixtureId}:${clubId}`
}

export function loadDraft(storage, fixtureId, clubId, allowedIds) {
  try {
    const raw = JSON.parse(storage?.getItem(draftKey(fixtureId, clubId)) ?? 'null')
    if (!raw || typeof raw !== 'object' || typeof raw.scores !== 'object' || raw.scores === null) return {}
    const allowed = new Set(allowedIds)
    const scores = {}
    for (const [key, value] of Object.entries(raw.scores)) {
      const playerId = Number(key)
      if (allowed.has(playerId) && isValidScore(value)) scores[playerId] = value
    }
    return scores
  } catch {
    return {}
  }
}

export function saveDraft(storage, fixtureId, clubId, scores) {
  try {
    if (Object.keys(scores).length) storage?.setItem(draftKey(fixtureId, clubId), JSON.stringify({ scores }))
    else storage?.removeItem(draftKey(fixtureId, clubId))
  } catch { /* private mode or full storage: scores stay in memory */ }
}

export function clearDraft(storage, fixtureId, clubId) {
  try { storage?.removeItem(draftKey(fixtureId, clubId)) } catch { /* ignore */ }
}

// ---- tab visibility and lock flow ----

export function fanTabVisible(view) {
  return view?.enabled === true && (view.state === 'OPEN' || view.state === 'CLOSED')
}

export const COOKIE_BLOCKED_MESSAGE = 'Trình duyệt đang chặn cookie. Đăng nhập để chốt điểm.'

function lockErrorMessage(error) {
  if (error?.status === 429) {
    return error.retryAfterSeconds ? `Gửi quá nhiều lần. Thử lại sau ${error.retryAfterSeconds} giây.` : 'Gửi quá nhiều lần. Thử lại sau.'
  }
  if (error?.code === 'CLOSED') return 'Đã hết hạn chấm điểm trận này.'
  return error?.message || 'Chưa chốt được. Thử lại sau.'
}

const unknownOutcome = error => !error?.status || error.status >= 500 || error.code === 'INVALID'

/**
 * Locks one ballot. submit() posts the scores; reload() re-reads API 1 (which also issues the guest
 * cookie) and resolves to the match view or null. Returns { locked: true, club } or { locked: false, message }.
 */
export async function lockBallot({ clubId, submit, reload }) {
  const fromView = view => view?.clubs?.find(club => club.clubId === clubId) ?? null
  const safeReload = async () => { try { return await reload() } catch (error) { if (error?.name === 'AbortError') throw error; return null } }
  let retried = false
  for (;;) {
    try {
      return { locked: true, club: await submit() }
    } catch (error) {
      if (error?.name === 'AbortError') throw error
      if (error?.code === 'ALREADY_LOCKED') {
        const club = error.club ?? fromView(await safeReload())
        return club ? { locked: true, club } : { locked: false, message: lockErrorMessage(error) }
      }
      if (error?.code === 'GUEST_COOKIE_REQUIRED') {
        if (retried) return { locked: false, message: COOKIE_BLOCKED_MESSAGE }
        retried = true
        await safeReload()
        continue
      }
      if (unknownOutcome(error)) {
        // The POST may have reached the server: trust API 1, never guess.
        const club = fromView(await safeReload())
        if (club?.myBallot) return { locked: true, club }
        return { locked: false, message: 'Chưa chốt được. Kiểm tra mạng rồi thử lại.' }
      }
      return { locked: false, message: lockErrorMessage(error) }
    }
  }
}
