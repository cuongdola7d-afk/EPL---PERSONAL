const BASE = '/api/minigame/grid'

const instant = value => typeof value === 'string' && Number.isFinite(Date.parse(value))
const isoDate = value => typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)
const integer = (value, min, max = Number.MAX_SAFE_INTEGER) =>
  Number.isSafeInteger(value) && value >= min && value <= max
const text = value => typeof value === 'string' && value.trim().length > 0

export class GridError extends Error {
  constructor(message, { status = 0, code = '' } = {}) {
    super(message)
    this.status = status
    this.code = code
  }
}

export function isValidGridInfo(data) {
  return !!data && typeof data === 'object' &&
    data.enabled === true &&
    (data.puzzleNumber === null || integer(data.puzzleNumber, 1)) &&
    isoDate(data.date) &&
    instant(data.nextAt) &&
    instant(data.serverTime)
}

export function isValidGridToday(data) {
  if (!data || typeof data !== 'object') return false
  return integer(data.puzzleNumber, 1) &&
    isoDate(data.date) &&
    instant(data.nextAt) &&
    instant(data.serverTime) &&
    Array.isArray(data.rows) && data.rows.length === 3 &&
    Array.isArray(data.cols) && data.cols.length === 3 &&
    ['IN_PROGRESS', 'COMPLETED', 'GAVE_UP'].includes(data.status) &&
    integer(data.guessCount, 0) &&
    integer(data.wrongCount, 0) &&
    Array.isArray(data.filledCells)
}

export function isValidGridGuessResult(data) {
  return !!data && typeof data === 'object' &&
    typeof data.correct === 'boolean' &&
    isValidGridToday(data.today)
}

export function isValidGridStats(data) {
  return !!data && typeof data === 'object' &&
    integer(data.gamesPlayed, 0) &&
    integer(data.completedGames, 0) &&
    integer(data.perfectGames, 0) &&
    (data.bestRarityScore === null || integer(data.bestRarityScore, 0))
}

let cachedCsrf = null
const refreshedKeys = new Set()

export function clearGridCsrfCache() {
  cachedCsrf = null
}

export function resetGridSessionRefreshGuard() {
  refreshedKeys.clear()
}

function refreshSessionOnce(key) {
  if (refreshedKeys.has(key)) return false
  refreshedKeys.add(key)
  globalThis.window?.dispatchEvent(new Event('prismaxi-session-refresh'))
  return true
}

async function fetchCsrfToken(signal, { forceRefresh = false, refreshKey = null } = {}) {
  if (!forceRefresh && cachedCsrf) return cachedCsrf
  let res, csrf
  try {
    res = await fetch('/api/auth/csrf', { credentials: 'include', cache: 'no-store', signal })
  } catch (failure) {
    if (failure.name === 'AbortError') throw failure
    throw new GridError('Không kết nối được để xác nhận phiên. Vui lòng thử lại.')
  }
  if (!res.ok) {
    cachedCsrf = null
    if (refreshKey && [401, 403].includes(res.status)) refreshSessionOnce(refreshKey)
    throw new GridError('Không xác nhận được phiên đăng nhập. Vui lòng thử lại.', { status: res.status })
  }
  try { csrf = await res.json() }
  catch { throw new GridError('Không nhận được mã xác nhận phiên. Vui lòng thử lại.') }
  if (!text(csrf?.headerName) || !text(csrf.token)) {
    throw new GridError('Không nhận được mã xác nhận phiên. Vui lòng thử lại.')
  }
  cachedCsrf = { headerName: csrf.headerName, token: csrf.token }
  return cachedCsrf
}

async function request(path, {
  method = 'GET',
  accountId,
  body,
  signal,
  omitCredentials = false,
  useHttpCache = false,
  _retriedCsrf = false,
} = {}) {
  const headers = { Accept: 'application/json' }
  if (accountId != null) headers['X-PrismaXI-Account-ID'] = String(accountId)

  const refreshKey = omitCredentials ? null : `${accountId ?? 'anon'}:${method}:${path}`
  const isMutation = method !== 'GET'
  if (isMutation) {
    const csrf = await fetchCsrfToken(signal, { forceRefresh: _retriedCsrf, refreshKey })
    headers[csrf.headerName] = csrf.token
    if (body !== undefined) headers['Content-Type'] = 'application/json'
  }

  let response
  try {
    response = await fetch(`${BASE}${path}`, {
      method,
      headers,
      credentials: omitCredentials ? 'omit' : 'include',
      cache: useHttpCache ? 'default' : 'no-store',
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal,
    })
  } catch (failure) {
    if (failure.name === 'AbortError') throw failure
    throw new GridError('Không kết nối được tới máy chủ. Vui lòng thử lại.')
  }

  if (response.status === 403 && isMutation && !_retriedCsrf) {
    cachedCsrf = null
    return request(path, { method, accountId, body, signal, omitCredentials, useHttpCache, _retriedCsrf: true })
  }

  let payload = null
  try { payload = await response.json() } catch { payload = null }

  if (!response.ok) {
    const code = payload?.code || ''
    // Public /info (omitCredentials) MUST NEVER refresh session on 401/403/404.
    // Authenticated endpoints refresh at most once per (accountId, method, path).
    if (!omitCredentials && (response.status === 401 || response.status === 403 || code === 'SESSION_CHANGED')) {
      cachedCsrf = null
      refreshSessionOnce(refreshKey)
    }
    const message = payload?.message
      || (response.status === 404 ? 'Tính năng Lưới cầu thủ 3×3 chưa được bật.' : 'Không thể xử lý yêu cầu Lưới cầu thủ.')
    throw new GridError(message, { status: response.status, code })
  }

  if (refreshKey) refreshedKeys.delete(refreshKey)
  return payload
}

export async function fetchGridInfo(signal, { bypassCache = false } = {}) {
  const data = await request('/info', {
    signal,
    omitCredentials: true,
    useHttpCache: !bypassCache,
  })
  if (!isValidGridInfo(data)) {
    throw new GridError('Dữ liệu Lưới cầu thủ không đúng định dạng.')
  }
  return data
}

export async function fetchGridToday(accountId, signal) {
  const data = await request('/today', { accountId, signal })
  if (!isValidGridToday(data)) {
    throw new GridError('Dữ liệu ván Lưới cầu thủ không đúng định dạng.')
  }
  return data
}

export async function submitGridGuess(accountId, playerId, signal) {
  const data = await request('/today/guesses', {
    method: 'POST',
    accountId,
    body: { playerId },
    signal,
  })
  if (!isValidGridGuessResult(data)) {
    throw new GridError('Phản hồi lượt đoán không đúng định dạng.')
  }
  return data
}

export async function giveUpGrid(accountId, signal) {
  const data = await request('/today/give-up', {
    method: 'POST',
    accountId,
    signal,
  })
  if (!isValidGridToday(data)) {
    throw new GridError('Phản hồi kết thúc ván không đúng định dạng.')
  }
  return data
}

export async function fetchGridStats(accountId, signal) {
  const data = await request('/stats', { accountId, signal })
  if (!isValidGridStats(data)) {
    throw new GridError('Dữ liệu thống kê không đúng định dạng.')
  }
  return data
}
