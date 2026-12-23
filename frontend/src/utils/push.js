// Pure rules of the push notification UI. Tests pass plain objects; the browser layer lives in push/.
import { inAppBrowser, isAppleMobile } from './fanSave.js'

const BELL_STATUSES = new Set(['SCHEDULED', 'TIMED', 'LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT'])

/**
 * Which help sheet replaces the permission prompt, or null when the prompt may be shown.
 * Order matters: in-app browsers first (also on iPhone), then iPhone outside the home screen,
 * then an iPhone app too old for push, then a blocked permission, then any other unsupported browser.
 */
export function helpSheetFor({ userAgent = '', platform = '', maxTouchPoints = 0, standalone = false,
  supported = false, permission = 'default' } = {}) {
  if (inAppBrowser(userAgent)) return 'in-app'
  const apple = isAppleMobile({ userAgent, platform, maxTouchPoints })
  if (apple && !standalone) return 'ios-install'
  if (apple && !supported) return 'ios-version'
  if (permission === 'denied') return 'denied'
  if (!supported) return 'unsupported'
  return null
}

/** The device really receives notifications: permission, a live browser subscription, a registered device. */
export function isReceiving(state) {
  return state?.permission === 'granted' && state.subscribed === true && state.registered === true
}

export function clubBellOn(state, clubId) {
  return isReceiving(state) && state.clubs.includes(clubId)
}

export function matchBellDefault(match, clubs) {
  return clubs.includes(match.homeClubId) || clubs.includes(match.awayClubId)
}

function storedBell(state, fixtureId) {
  return state.matches.find(bell => bell.fixtureId === fixtureId) ?? null
}

export function matchBellWanted(state, match) {
  return storedBell(state, match.id)?.enabled ?? matchBellDefault(match, state.clubs)
}

export function matchBellOn(state, match) {
  return isReceiving(state) && matchBellWanted(state, match)
}

/** A wish equal to the default needs no row: DELETE. Otherwise store it with PUT. */
export function matchBellRequest(match, clubs, wanted) {
  return wanted === matchBellDefault(match, clubs) ? { method: 'DELETE' } : { method: 'PUT', enabled: wanted }
}

export function matchBellEligible(match, season) {
  return season === 2026 && !!match && BELL_STATUSES.has(match.status)
}

/** Matches switched on one by one whose status is known and not over. */
export function individualMatchIds(state, statuses) {
  return state.matches
    .filter(bell => bell.enabled && BELL_STATUSES.has(statuses.get(bell.fixtureId)))
    .map(bell => bell.fixtureId)
}

export function headerCount(state, statuses) {
  return isReceiving(state) ? state.clubs.length + individualMatchIds(state, statuses).length : 0
}

export function base64UrlToBytes(text) {
  const base64 = text.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(text.length / 4) * 4, '=')
  const binary = atob(base64)
  return Uint8Array.from(binary, char => char.charCodeAt(0))
}

/** Whether a subscription's applicationServerKey is the server's current VAPID key. */
export function sameKey(buffer, vapidKey) {
  if (!buffer || !vapidKey) return false
  const a = new Uint8Array(buffer)
  const b = base64UrlToBytes(vapidKey)
  return a.length === b.length && a.every((byte, index) => byte === b[index])
}
