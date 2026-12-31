// Live score for the club page "Trận kế tiếp" box outside the matches tab: snapshots of /api/live/matches
// (server memory only, no SSE connection), loaded once and then every 60 seconds while the browser tab is visible.
import { kickoffInstant } from './matchTime.js'
import { matchPhase } from './matchPhase.js'

export const FEATURED_LIVE_POLL_MS = 60_000
const BEFORE_KICKOFF_MS = 5 * 60_000
const AFTER_KICKOFF_MS = 4 * 60 * 60_000

/** True while the match may have live data: DB LIVE, or from 5 minutes before kickoff to 4 hours after. */
export function featuredLiveNeeded(match, nowMs = Date.now()) {
  if (!match) return false
  const phase = matchPhase(match.status)
  if (phase === 'finished' || phase === 'other') return false
  if (phase === 'live') return true
  const kickoff = kickoffInstant(match)?.getTime()
  if (!Number.isFinite(kickoff)) return false
  return nowMs >= kickoff - BEFORE_KICKOFF_MS && nowMs <= kickoff + AFTER_KICKOFF_MS
}

/**
 * Polls the live snapshot for one match. update(match) sets or changes the match (a new id drops the old live
 * state); nothing is requested while featuredLiveNeeded is false or the tab is hidden. A failed request keeps the
 * last live state. stop() ends the timer and cancels a request in flight.
 * onLiveState(fixtureId, liveState | null) reports the state of that fixture after each successful load.
 */
export function createFeaturedLivePoller({
  fetchList,
  onLiveState,
  now = () => Date.now(),
  isVisible = () => typeof document === 'undefined' || document.visibilityState === 'visible',
  setIntervalFn = setInterval,
  clearIntervalFn = clearInterval,
  intervalMs = FEATURED_LIVE_POLL_MS,
}) {
  let match = null
  let controller = null
  let stopped = false

  function check() {
    if (stopped || controller || !match || !isVisible() || !featuredLiveNeeded(match, now())) return
    const fixtureId = match.id
    const current = new AbortController()
    controller = current
    Promise.resolve()
      .then(() => fetchList(current.signal))
      .then((list) => {
        if (current.signal.aborted || stopped || match?.id !== fixtureId) return
        const found = Array.isArray(list) ? list.find((item) => item?.fixtureId === fixtureId) ?? null : null
        onLiveState(fixtureId, found)
      })
      .catch(() => { /* keep the last live state */ })
      .finally(() => { if (controller === current) controller = null })
  }

  const timer = setIntervalFn(check, intervalMs)

  return {
    update(next) {
      if (stopped) return
      const changed = (next?.id ?? null) !== (match?.id ?? null)
      match = next ?? null
      if (changed) {
        controller?.abort()
        controller = null
        if (next) onLiveState(next.id, null)
      }
      check()
    },
    stop() {
      stopped = true
      clearIntervalFn(timer)
      controller?.abort()
      controller = null
    },
  }
}
