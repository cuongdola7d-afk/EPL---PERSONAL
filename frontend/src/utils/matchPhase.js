// One rule for the state of a match, shared by every screen.
// Whichever source reports the end first wins, and a finished match never goes back to "live":
// the DB (football-data) FINISHED/AWARDED or live data (FPL) FT both mean finished.

export const DB_LIVE_STATUSES = new Set(['LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT'])
export const DB_FINISHED_STATUSES = new Set(['FINISHED', 'AWARDED'])
export const DB_OTHER_STATUSES = new Set(['POSTPONED', 'CANCELLED', 'SUSPENDED'])

/**
 * @param {string|null|undefined} status DB status of the fixture
 * @param {{status?: string}|null|undefined} liveState live state from /api/live (PRE, LIVE, FT) or null
 * @returns {'finished'|'other'|'live'|'upcoming'}
 */
export function matchPhase(status, liveState = null) {
  const liveStatus = liveState?.status
  if (DB_FINISHED_STATUSES.has(status) || liveStatus === 'FT') return 'finished'
  if (DB_OTHER_STATUSES.has(status)) return 'other'
  if (liveStatus === 'LIVE' || DB_LIVE_STATUSES.has(status)) return 'live'
  return 'upcoming'
}
