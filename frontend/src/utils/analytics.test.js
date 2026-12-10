import test from 'node:test'
import assert from 'node:assert/strict'
import {
  getVisitorId,
  isAnalyticsOptedOut,
  OPTOUT_KEY,
  resolvePageKey,
  sendPageview,
  setAnalyticsOptOut,
} from './analytics.js'

function createMemoryStorage() {
  const store = new Map()
  return {
    store,
    getItem: key => (store.has(key) ? store.get(key) : null),
    setItem: (key, val) => store.set(key, String(val)),
    removeItem: key => store.delete(key),
  }
}

test('resolvePageKey returns fixed page keys without entity IDs or URLs', () => {
  assert.equal(resolvePageKey({ page: 'clubs' }), 'home')
  assert.equal(resolvePageKey({ page: 'matches' }), 'schedule')
  assert.equal(resolvePageKey({ page: 'matches', matchRoute: { matchId: 1000560649 } }), 'match-detail')
  assert.equal(resolvePageKey({ page: 'players', playerDetail: { playerId: 2000030002 } }), 'player')
  assert.equal(resolvePageKey({ page: 'clubs', clubRoute: { clubId: 1000000402 } }), 'club')
  assert.equal(resolvePageKey({ page: 'standings' }), 'standings')
  assert.equal(resolvePageKey({ page: 'fantasy' }), 'fantasy')
  assert.equal(resolvePageKey({ page: 'minigame' }), 'minigame')
  assert.equal(resolvePageKey({ page: 'admin' }), 'admin')
  assert.equal(resolvePageKey({ page: 'clubs', liveTest: true }), null)
})

test('getVisitorId persists UUID in storage and falls back when storage throws', () => {
  const storage = createMemoryStorage()
  const first = getVisitorId(storage)
  const second = getVisitorId(storage)
  assert.match(first, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i)
  assert.equal(second, first)

  const brokenStorage = {
    getItem() { throw new Error('blocked') },
    setItem() { throw new Error('quota') },
  }
  const fallback = getVisitorId(brokenStorage)
  assert.match(fallback, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i)
})

test('setAnalyticsOptOut toggles OPTOUT_KEY and handles storage errors safely', () => {
  const storage = createMemoryStorage()
  assert.equal(OPTOUT_KEY, 'prismaxi_analytics_optout')
  assert.equal(isAnalyticsOptedOut(storage), false)

  setAnalyticsOptOut(true, storage)
  assert.equal(storage.getItem(OPTOUT_KEY), '1')
  assert.equal(isAnalyticsOptedOut(storage), true)

  setAnalyticsOptOut(false, storage)
  assert.equal(storage.getItem(OPTOUT_KEY), null)
  assert.equal(isAnalyticsOptedOut(storage), false)

  const brokenStorage = {
    getItem() { throw new Error('blocked') },
    setItem() { throw new Error('quota') },
    removeItem() { throw new Error('blocked') },
  }
  assert.equal(isAnalyticsOptedOut(brokenStorage), false)
  assert.doesNotThrow(() => setAnalyticsOptOut(true, brokenStorage))
  assert.doesNotThrow(() => setAnalyticsOptOut(false, brokenStorage))
})

test('sendPageview skips beacon, fetch, and visitorId creation when opted out, and sends when not opted out', () => {
  const origWindow = Object.getOwnPropertyDescriptor(globalThis, 'window')
  const origNavigator = Object.getOwnPropertyDescriptor(globalThis, 'navigator')
  const origFetch = Object.getOwnPropertyDescriptor(globalThis, 'fetch')

  const storage = createMemoryStorage()
  let beaconCalls = 0
  let fetchCalls = 0

  Object.defineProperty(globalThis, 'window', {
    value: { localStorage: storage },
    configurable: true,
    writable: true,
  })
  Object.defineProperty(globalThis, 'navigator', {
    value: {
      sendBeacon: () => {
        beaconCalls += 1
        return true
      },
    },
    configurable: true,
    writable: true,
  })
  Object.defineProperty(globalThis, 'fetch', {
    value: () => {
      fetchCalls += 1
      return Promise.resolve({ ok: true })
    },
    configurable: true,
    writable: true,
  })

  try {
    setAnalyticsOptOut(true, storage)
    sendPageview('home')
    assert.equal(beaconCalls, 0)
    assert.equal(fetchCalls, 0)
    assert.equal(storage.getItem('prismaxi_visitor_id'), null)

    setAnalyticsOptOut(false, storage)
    sendPageview('home')
    assert.equal(beaconCalls, 1)
    assert.equal(fetchCalls, 0)
  } finally {
    if (origWindow) Object.defineProperty(globalThis, 'window', origWindow)
    else delete globalThis.window
    if (origNavigator) Object.defineProperty(globalThis, 'navigator', origNavigator)
    else delete globalThis.navigator
    if (origFetch) Object.defineProperty(globalThis, 'fetch', origFetch)
    else delete globalThis.fetch
  }
})
