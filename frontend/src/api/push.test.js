import test from 'node:test'
import assert from 'node:assert/strict'
import {
  PushError, fetchPushConfig, fetchPushMe, isValidPushMe, saveSubscription, followClub, unfollowClub,
  setMatchBell, clearMatchBell, savePreferences, sendTestPush,
} from './push.js'

function json(status, body, headers = {}) {
  return { ok: status >= 200 && status < 300, status, headers: { get: name => headers[name] ?? null },
    json: async () => { if (body === undefined) throw new SyntaxError('empty'); return body } }
}

function mockFetch(handler) {
  const previous = globalThis.fetch
  const calls = []
  globalThis.fetch = async (url, options = {}) => {
    calls.push({ url: String(url), options })
    if (String(url) === '/api/auth/csrf') return json(200, { headerName: 'X-XSRF-TOKEN', token: 'tok' })
    return handler(String(url), options)
  }
  return { calls, writes: () => calls.filter(call => call.url !== '/api/auth/csrf'), restore: () => { globalThis.fetch = previous } }
}

const me = { enabled: true, registered: true, clubs: [65], matches: [{ fixtureId: 9, enabled: false }],
  preferences: { kickoff: true, goals: true, fullTime: true, night: false } }

test('config is read same-origin with credentials; disabled has no key', async () => {
  const mock = mockFetch(() => json(200, { enabled: false, vapidPublicKey: null }))
  try {
    assert.deepEqual(await fetchPushConfig(), { enabled: false, vapidPublicKey: null })
    assert.equal(mock.calls[0].url, '/api/push/config')
    assert.equal(mock.calls[0].options.credentials, 'include')
    assert.equal(mock.calls[0].options.cache, 'no-store')
  } finally { mock.restore() }
})

test('an enabled config without a key, or garbage, is rejected', async () => {
  for (const body of [{ enabled: true, vapidPublicKey: null }, { enabled: 'yes' }, null, []]) {
    const mock = mockFetch(() => json(200, body))
    try { await assert.rejects(fetchPushConfig(), { code: 'INVALID' }) } finally { mock.restore() }
  }
})

test('me is validated', async () => {
  assert.equal(isValidPushMe(me), true)
  assert.equal(isValidPushMe({ ...me, clubs: ['65'] }), false)
  assert.equal(isValidPushMe({ ...me, matches: [{ fixtureId: 9 }] }), false)
  assert.equal(isValidPushMe({ ...me, preferences: { kickoff: true } }), false)
  const mock = mockFetch(() => json(200, me))
  try { assert.deepEqual(await fetchPushMe(), me) } finally { mock.restore() }
  const bad = mockFetch(() => json(200, { ...me, registered: 'no' }))
  try { await assert.rejects(fetchPushMe(), { code: 'INVALID' }) } finally { bad.restore() }
})

test('writes send CSRF, JSON bodies and accept an empty 204', async () => {
  const mock = mockFetch(() => json(204, undefined))
  try {
    await saveSubscription({ endpoint: 'https://fcm.googleapis.com/x', keys: { p256dh: 'P', auth: 'A' } })
    await followClub(65)
    await unfollowClub(65)
    await setMatchBell(9, false)
    await clearMatchBell(9)
    await savePreferences({ kickoff: true, goals: false, fullTime: true, night: true })
    const writes = mock.writes().map(call => [call.options.method, call.url, call.options.body ?? null])
    assert.deepEqual(writes, [
      ['PUT', '/api/push/subscription', JSON.stringify({ endpoint: 'https://fcm.googleapis.com/x', keys: { p256dh: 'P', auth: 'A' } })],
      ['PUT', '/api/push/follows/65', null],
      ['DELETE', '/api/push/follows/65', null],
      ['PUT', '/api/push/matches/9', JSON.stringify({ enabled: false })],
      ['DELETE', '/api/push/matches/9', null],
      ['PUT', '/api/push/preferences', JSON.stringify({ kickoff: true, goals: false, fullTime: true, night: true })],
    ])
    for (const call of mock.writes()) {
      assert.equal(call.options.headers['X-XSRF-TOKEN'], 'tok')
      assert.equal(call.options.credentials, 'include')
    }
  } finally { mock.restore() }
})

test('server errors carry status, code and Retry-After', async () => {
  const mock = mockFetch(() => json(429, { code: 'PUSH_RATE_LIMITED', message: 'Chậm lại', retryAfterSeconds: 30 }, { 'Retry-After': '30' }))
  try {
    const failure = await followClub(65).catch(error => error)
    assert.ok(failure instanceof PushError)
    assert.equal(failure.status, 429)
    assert.equal(failure.code, 'PUSH_RATE_LIMITED')
    assert.equal(failure.retryAfterSeconds, 30)
  } finally { mock.restore() }
  const conflict = mockFetch(() => json(409, { code: 'SUBSCRIPTION_REQUIRED', message: 'x' }))
  try { await assert.rejects(sendTestPush(), { status: 409, code: 'SUBSCRIPTION_REQUIRED' }) } finally { conflict.restore() }
  const down = mockFetch(() => { throw new TypeError('offline') })
  try { await assert.rejects(followClub(65), { code: 'NETWORK' }) } finally { down.restore() }
})

test('test send expects the queued answer', async () => {
  const mock = mockFetch(() => json(202, { queued: true }))
  try {
    assert.deepEqual(await sendTestPush(), { queued: true })
    assert.equal(mock.writes()[0].options.method, 'POST')
    assert.equal(mock.writes()[0].url, '/api/push/test')
  } finally { mock.restore() }
})
