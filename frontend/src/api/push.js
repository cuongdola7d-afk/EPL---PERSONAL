import { fetchCsrfToken } from './auth.js'

// Web push: always same-origin with credentials, so the device cookie reaches the server.
const BASE = '/api/push'

export class PushError extends Error {
  constructor(message, { status = 0, code = '', retryAfterSeconds = null } = {}) {
    super(message)
    this.status = status
    this.code = code
    this.retryAfterSeconds = retryAfterSeconds
  }
}

const id = value => Number.isSafeInteger(value) && value > 0
const flag = value => typeof value === 'boolean'
const count = value => Number.isSafeInteger(value) && value >= 0
const text = value => typeof value === 'string'
const club = value => !!value && id(value.id) && text(value.name)
const time = value => text(value) && !Number.isNaN(Date.parse(value))

export function isValidPushConfig(data) {
  return !!data && typeof data === 'object' && flag(data.enabled) &&
    (!data.enabled || (typeof data.vapidPublicKey === 'string' && data.vapidPublicKey.length > 0))
}

/** /me: the bells of matches not over yet, with both clubs, and the inbox's unread count. */
export function isValidPushMe(data) {
  const p = data?.preferences
  return !!data && typeof data === 'object' && flag(data.enabled) && flag(data.registered) &&
    Array.isArray(data.clubs) && data.clubs.every(id) && count(data.unread) &&
    Array.isArray(data.matches) && data.matches.every(bell => bell && id(bell.fixtureId) && flag(bell.enabled)
      && club(bell.home) && club(bell.away)) &&
    !!p && flag(p.kickoff) && flag(p.goals) && flag(p.redCards) && flag(p.fullTime) && flag(p.night)
}

const inboxItem = item => !!item && id(item.id) && text(item.type) && text(item.title) && text(item.body)
  && text(item.url) && time(item.createdAt) && flag(item.read)

/** /inbox: per match (newest first) its messages (newest first). */
export function isValidPushInbox(data) {
  return !!data && typeof data === 'object' && count(data.unread) && Array.isArray(data.matches)
    && data.matches.every(match => match && id(match.fixtureId) && club(match.home) && club(match.away)
      && Array.isArray(match.items) && match.items.length > 0 && match.items.every(inboxItem))
}

function retryAfter(response, payload) {
  const header = response.headers?.get?.('Retry-After')
  const seconds = header && /^\d+$/.test(header) ? Number(header) : payload?.retryAfterSeconds
  return Number.isFinite(seconds) && seconds > 0 ? Math.ceil(seconds) : null
}

async function request(path, { method = 'GET', body, signal, headers = {} } = {}) {
  let response
  try {
    response = await fetch(`${BASE}${path}`, {
      method,
      credentials: 'include',
      cache: 'no-store',
      headers: { Accept: 'application/json', ...headers, ...(body ? { 'Content-Type': 'application/json' } : {}) },
      body: body ? JSON.stringify(body) : undefined,
      signal,
    })
  } catch (failure) {
    if (failure.name === 'AbortError') throw failure
    throw new PushError('Không kết nối được máy chủ.', { code: 'NETWORK' })
  }
  if (response.status === 204) return null
  let payload = null
  try { payload = await response.json() } catch { payload = null }
  if (!response.ok) {
    throw new PushError(payload?.message || 'Không xử lý được yêu cầu.', {
      status: response.status,
      code: payload?.code || (response.status >= 500 ? 'SERVER' : ''),
      retryAfterSeconds: response.status === 429 ? retryAfter(response, payload) : null,
    })
  }
  if (payload === null) throw new PushError('Máy chủ trả về dữ liệu không hợp lệ.', { status: response.status, code: 'INVALID' })
  return payload
}

async function write(path, method, body) {
  let csrf
  try { csrf = await fetchCsrfToken() }
  catch (failure) {
    throw new PushError('Không kết nối được máy chủ.', { status: failure.status ?? 0, code: failure.status ? 'CSRF' : 'NETWORK' })
  }
  return request(path, { method, body, headers: { [csrf.headerName]: csrf.token } })
}

export async function fetchPushConfig(signal) {
  const data = await request('/config', { signal })
  if (!isValidPushConfig(data)) throw new PushError('Cấu hình thông báo không đúng định dạng.', { code: 'INVALID' })
  return data
}

/** Issues the device cookie on the first call: call it once, never in parallel. */
export async function fetchPushMe(signal) {
  const data = await request('/me', { signal })
  if (!isValidPushMe(data)) throw new PushError('Dữ liệu thông báo không đúng định dạng.', { code: 'INVALID' })
  return data
}

export async function fetchPushInbox(signal) {
  const data = await request('/inbox', { signal })
  if (!isValidPushInbox(data)) throw new PushError('Dữ liệu thông báo không đúng định dạng.', { code: 'INVALID' })
  return data
}

/** Read up to this message, the newest the page has shown: one that arrives later stays unread. */
export const markInboxSeen = eventId => write('/inbox/seen', 'POST', { eventId })

export const saveSubscription = ({ endpoint, keys }) =>
  write('/subscription', 'PUT', { endpoint, keys: { p256dh: keys.p256dh, auth: keys.auth } })
export const followClub = clubId => write(`/follows/${encodeURIComponent(clubId)}`, 'PUT')
export const unfollowClub = clubId => write(`/follows/${encodeURIComponent(clubId)}`, 'DELETE')
export const setMatchBell = (fixtureId, enabled) => write(`/matches/${encodeURIComponent(fixtureId)}`, 'PUT', { enabled })
export const clearMatchBell = fixtureId => write(`/matches/${encodeURIComponent(fixtureId)}`, 'DELETE')
export const savePreferences = ({ kickoff, goals, redCards, fullTime, night }) =>
  write('/preferences', 'PUT', { kickoff, goals, redCards, fullTime, night })

export async function sendTestPush() {
  const data = await write('/test', 'POST')
  if (data?.queued !== true) throw new PushError('Máy chủ trả về dữ liệu không hợp lệ.', { code: 'INVALID' })
  return data
}
