import { fetchCsrfToken } from './auth.js'

// "Fan chấm điểm": always same-origin with credentials, so the guest cookie and session reach the server.
const BASE = '/api/fan-ratings'
const STATES = new Set(['NOT_OPEN', 'OPEN', 'CLOSED'])

export class FanRatingError extends Error {
  constructor(message, { status = 0, code = '', club = null, retryAfterSeconds = null } = {}) {
    super(message)
    this.status = status
    this.code = code
    this.club = club
    this.retryAfterSeconds = retryAfterSeconds
  }
}

const id = value => Number.isSafeInteger(value) && value > 0
const score = value => typeof value === 'number' && Number.isFinite(value)
const nullableScore = value => value === null || score(value)

function isValidBallot(ballot) {
  return ballot === null || (!!ballot && typeof ballot.lockedAt === 'string' && Array.isArray(ballot.scores) &&
    ballot.scores.every(item => item && id(item.playerId) && score(item.score)))
}

function isValidFan(fan) {
  return fan === null || (!!fan && Array.isArray(fan.players) &&
    fan.players.every(item => item && id(item.playerId) && nullableScore(item.average) && Number.isInteger(item.count)))
}

export function isValidFanClub(club) {
  return !!club && id(club.clubId) && Array.isArray(club.playerIds) && club.playerIds.every(id) &&
    isValidBallot(club.myBallot) && isValidFan(club.fan)
}

export function isValidFanMatch(data) {
  if (!data || typeof data !== 'object' || typeof data.enabled !== 'boolean') return false
  if (!data.enabled) return true
  return STATES.has(data.state) && typeof data.closesAt === 'string' &&
    Array.isArray(data.clubs) && data.clubs.length === 2 && data.clubs.every(isValidFanClub)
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
    throw new FanRatingError('Không kết nối được máy chủ.', { code: 'NETWORK' })
  }
  let payload = null
  try { payload = await response.json() } catch { payload = null }
  if (!response.ok) {
    throw new FanRatingError(payload?.message || 'Không xử lý được yêu cầu.', {
      status: response.status,
      code: payload?.code || (response.status >= 500 ? 'SERVER' : ''),
      club: isValidFanClub(payload?.club) ? payload.club : null,
      retryAfterSeconds: response.status === 429 ? retryAfter(response, payload) : null,
    })
  }
  if (payload === null) throw new FanRatingError('Máy chủ trả về dữ liệu không hợp lệ.', { status: response.status, code: 'INVALID' })
  return payload
}

export async function fetchFanMatch(fixtureId, signal) {
  const data = await request(`/matches/${encodeURIComponent(fixtureId)}`, { signal })
  if (!isValidFanMatch(data)) throw new FanRatingError('Dữ liệu chấm điểm không đúng định dạng.', { code: 'INVALID' })
  return data
}

export async function submitFanBallot(fixtureId, clubId, scores, signal) {
  let csrf
  try { csrf = await fetchCsrfToken(signal) }
  catch (failure) {
    if (failure.name === 'AbortError') throw failure
    throw new FanRatingError('Không kết nối được máy chủ.', { status: failure.status ?? 0, code: failure.status ? 'CSRF' : 'NETWORK' })
  }
  const data = await request(`/matches/${encodeURIComponent(fixtureId)}/clubs/${encodeURIComponent(clubId)}/ballot`, {
    method: 'POST',
    headers: { [csrf.headerName]: csrf.token },
    body: { scores },
    signal,
  })
  if (!isValidFanClub(data)) throw new FanRatingError('Máy chủ trả về dữ liệu không hợp lệ.', { code: 'INVALID' })
  return data
}
