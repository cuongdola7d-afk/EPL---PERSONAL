import test from 'node:test'
import assert from 'node:assert/strict'
import { FanRatingError, fetchFanMatch, isValidFanMatch, submitFanBallot } from './fanRatings.js'

const club = { clubId: 7, playerIds: [1, 2], myBallot: null, fan: null }
const openMatch = { enabled: true, state: 'OPEN', closesAt: '2026-12-25T00:00:00Z', clubs: [club, { ...club, clubId: 8 }] }

function json(status, body, headers = {}) {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: name => headers[name] ?? null },
    json: async () => body,
  }
}

function mockFetch(handler) {
  const previous = globalThis.fetch
  const calls = []
  globalThis.fetch = async (url, options = {}) => {
    calls.push({ url: String(url), options })
    return handler(String(url), options)
  }
  return { calls, restore: () => { globalThis.fetch = previous } }
}

test('flag off is a valid answer and needs no clubs', async () => {
  assert.equal(isValidFanMatch({ enabled: false }), true)
  const mock = mockFetch(() => json(200, { enabled: false }))
  try {
    assert.deepEqual(await fetchFanMatch(1000560699), { enabled: false })
    assert.equal(mock.calls[0].url, '/api/fan-ratings/matches/1000560699')
    assert.equal(mock.calls[0].options.credentials, 'include')
  } finally { mock.restore() }
})

test('malformed match data is rejected', async () => {
  assert.equal(isValidFanMatch({ enabled: true, state: 'OPEN', closesAt: 'x', clubs: [club] }), false)
  const mock = mockFetch(() => json(200, { enabled: true, state: 'WHATEVER' }))
  try { await assert.rejects(fetchFanMatch(1), { code: 'INVALID' }) } finally { mock.restore() }
})

test('ballot POST sends CSRF header and scores', async () => {
  const mock = mockFetch(url => (url === '/api/auth/csrf'
    ? json(200, { headerName: 'X-XSRF-TOKEN', token: 'abc' })
    : json(200, { ...club, myBallot: { lockedAt: 'now', scores: [{ playerId: 1, score: 7.5 }] } })))
  try {
    const saved = await submitFanBallot(5, 7, [{ playerId: 1, score: 7.5 }])
    assert.equal(saved.myBallot.scores[0].score, 7.5)
    const post = mock.calls[1]
    assert.equal(post.url, '/api/fan-ratings/matches/5/clubs/7/ballot')
    assert.equal(post.options.method, 'POST')
    assert.equal(post.options.headers['X-XSRF-TOKEN'], 'abc')
    assert.deepEqual(JSON.parse(post.options.body), { scores: [{ playerId: 1, score: 7.5 }] })
  } finally { mock.restore() }
})

test('409 keeps the code and the server ballot', async () => {
  const locked = { ...club, myBallot: { lockedAt: 'now', scores: [{ playerId: 1, score: 6 }] } }
  const mock = mockFetch(url => (url === '/api/auth/csrf'
    ? json(200, { headerName: 'X', token: 't' })
    : json(409, { code: 'ALREADY_LOCKED', message: 'Đã chốt.', club: locked })))
  try {
    await assert.rejects(submitFanBallot(5, 7, []), error =>
      error instanceof FanRatingError && error.status === 409 && error.code === 'ALREADY_LOCKED' && error.club.myBallot !== null)
  } finally { mock.restore() }
})

test('409 GUEST_COOKIE_REQUIRED is passed through for one resend', async () => {
  const mock = mockFetch(url => (url === '/api/auth/csrf'
    ? json(200, { headerName: 'X', token: 't' })
    : json(409, { code: 'GUEST_COOKIE_REQUIRED', message: 'Cần cookie.' })))
  try { await assert.rejects(submitFanBallot(5, 7, []), { code: 'GUEST_COOKIE_REQUIRED', club: null }) } finally { mock.restore() }
})

test('429 reads Retry-After from header or body', async () => {
  let header = { 'Retry-After': '90' }
  const mock = mockFetch(url => (url === '/api/auth/csrf'
    ? json(200, { headerName: 'X', token: 't' })
    : json(429, { code: 'RATE_LIMITED', retryAfterSeconds: 45 }, header)))
  try {
    await assert.rejects(submitFanBallot(5, 7, []), { status: 429, retryAfterSeconds: 90 })
    header = {}
    await assert.rejects(submitFanBallot(5, 7, []), { status: 429, retryAfterSeconds: 45 })
  } finally { mock.restore() }
})

test('offline becomes NETWORK, server errors become SERVER, abort is rethrown', async () => {
  let mode = 'offline'
  const mock = mockFetch(url => {
    if (mode === 'offline') throw new TypeError('Failed to fetch')
    if (mode === 'abort') throw Object.assign(new Error('aborted'), { name: 'AbortError' })
    return url === '/api/auth/csrf' ? json(200, { headerName: 'X', token: 't' }) : json(500, null)
  })
  try {
    await assert.rejects(fetchFanMatch(1), { code: 'NETWORK', status: 0 })
    await assert.rejects(submitFanBallot(1, 7, []), { code: 'NETWORK', status: 0 })
    mode = 'server'
    await assert.rejects(submitFanBallot(1, 7, []), { code: 'SERVER', status: 500 })
    mode = 'abort'
    await assert.rejects(fetchFanMatch(1), { name: 'AbortError' })
  } finally { mock.restore() }
})
