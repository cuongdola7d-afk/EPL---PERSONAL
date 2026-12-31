// Status badge of a match (tone, label, live dot): pure, so node --test can check it without JSX.
import { formatDetailLiveStatusBadge, formatLiveStatusBadge } from './liveScores.js'
import { matchPhase } from './matchPhase.js'

const LABELS = {
  FINISHED: 'Kết thúc',
  SCHEDULED: 'Sắp đá',
  TIMED: 'Sắp đá',
  POSTPONED: 'Hoãn',
  CANCELLED: 'Hủy',
  SUSPENDED: 'Tạm dừng',
  LIVE: 'Đang đá',
  IN_PLAY: 'Đang đá',
  PAUSED: 'Đang đá',
  EXTRA_TIME: 'Đang đá',
  PENALTY_SHOOTOUT: 'Đang đá',
  AWARDED: 'Kết quả xử lý',
}

export function matchStatusMeta(status, liveState = null, nowMs = Date.now(), { detail = false } = {}) {
  const phase = matchPhase(status, liveState)
  // Whichever source reports the end first wins: DB FINISHED with live still LIVE is over, and live FT is
  // over while the DB (football-data, synced every few minutes) still says it is in play.
  if (phase === 'finished') {
    if (status === 'AWARDED') {
      return { tone: 'cancelled', label: LABELS.AWARDED, isLive: false }
    }
    return { tone: 'done', label: 'Kết thúc', isLive: false }
  }
  if (phase === 'live') {
    if (liveState?.status === 'LIVE') {
      const formatter = detail ? formatDetailLiveStatusBadge : formatLiveStatusBadge
      return {
        tone: 'live',
        label: formatter(liveState, nowMs) ?? (detail ? 'Trực tiếp' : 'Đang đá'),
        isLive: true,
      }
    }
    return {
      tone: 'live',
      label: detail ? 'Trực tiếp' : (LABELS[status] ?? 'Đang đá'),
      isLive: true,
    }
  }
  if (status === 'SCHEDULED' || status === 'TIMED') {
    return {
      tone: 'up',
      label: 'Sắp đá',
      isLive: false,
    }
  }
  if (status === 'POSTPONED') {
    return {
      tone: 'postponed',
      label: 'Hoãn',
      isLive: false,
    }
  }
  return {
    tone: 'cancelled',
    label: LABELS[status] ?? status,
    isLive: false,
  }
}
