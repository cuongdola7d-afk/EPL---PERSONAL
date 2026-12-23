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

/** Matches switched on one by one; /me only lists matches that are not over. */
export function individualMatchIds(state) {
  return state.matches.filter(bell => bell.enabled).map(bell => bell.fixtureId)
}

/** A bell of /me as the match shape of the bell rules (it is not over, so it may still change). */
export function bellFromMatch(bell) {
  return { id: bell.fixtureId, homeClubId: bell.home.id, awayClubId: bell.away.id,
    homeClub: bell.home.name, awayClub: bell.away.name, status: 'TIMED' }
}

/** Bells only when push is on and really sends: a dry run, or a server without the field, shows nothing. */
export function pushVisible(config) {
  return config?.enabled === true && config.visible === true
}

export function badgeText(unread) {
  if (!Number.isSafeInteger(unread) || unread <= 0) return ''
  return unread > 9 ? '9+' : String(unread)
}

// Vietnam has no daylight saving time: UTC+7 all year.
const VIETNAM_MS = 7 * 60 * 60 * 1000
const vietnam = when => new Date(new Date(when).getTime() + VIETNAM_MS)
const two = value => String(value).padStart(2, '0')
const sameDay = (a, b) => a.getUTCFullYear() === b.getUTCFullYear() && a.getUTCMonth() === b.getUTCMonth()
  && a.getUTCDate() === b.getUTCDate()

/** "23:54" for a message of today in Vietnam, "26/12" for an earlier day. */
export function inboxTime(createdAt, now = new Date()) {
  const at = vietnam(createdAt)
  return sameDay(at, vietnam(now)) ? `${two(at.getUTCHours())}:${two(at.getUTCMinutes())}`
    : `${two(at.getUTCDate())}/${two(at.getUTCMonth() + 1)}`
}

/** "Hôm nay" and "Trước đó" (Vietnam time) by each match's newest message; the server's order is kept. */
export function inboxGroups(matches, now = new Date()) {
  const today = vietnam(now)
  const groups = []
  for (const match of matches) {
    const label = sameDay(vietnam(match.items[0].createdAt), today) ? 'Hôm nay' : 'Trước đó'
    if (groups.at(-1)?.label === label) groups.at(-1).matches.push(match)
    else groups.push({ label, matches: [match] })
  }
  return groups
}

export function newestInboxId(inbox) {
  return inbox?.matches?.[0]?.items?.[0]?.id ?? null
}

/** "Hết trận" whose link is the rating tab ("Bạn chấm mấy điểm?"), not "Xem lại trận đấu". */
export function opensRatingTab(item) {
  return item.type === 'FULL_TIME' && /[?&]tab=fan(&|$)/.test(item.url)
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
