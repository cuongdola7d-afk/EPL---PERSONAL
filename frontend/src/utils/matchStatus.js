// Status badge of a match (tone, label, live dot): pure, so node --test can check it without JSX.
import { formatDetailLiveStatusBadge, formatLiveStatusBadge } from './liveScores.js'

const LIVE_STATUSES = new Set(['LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT'])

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
  if (liveState?.status === 'LIVE') {
    const formatter = detail ? formatDetailLiveStatusBadge : formatLiveStatusBadge
    return {
      tone: 'live',
      label: formatter(liveState, nowMs) ?? (detail ? 'Trực tiếp' : 'Đang đá'),
      isLive: true,
    }
  }
  // Live data wins over the DB status, which football-data syncs only every 10 minutes: a match that live
  // data shows as finished is "Kết thúc" even while the DB still says it is in play.
  if (liveState?.status === 'FT') {
    return {
      tone: 'done',
      label: 'Kết thúc',
      isLive: false,
    }
  }
  if (LIVE_STATUSES.has(status)) {
    return {
      tone: 'live',
      label: detail ? 'Trực tiếp' : (LABELS[status] ?? 'Đang đá'),
      isLive: true,
    }
  }
  if (status === 'FINISHED') {
    return {
      tone: 'done',
      label: 'Kết thúc',
      isLive: false,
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
