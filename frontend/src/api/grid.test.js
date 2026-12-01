import test from 'node:test'
import assert from 'node:assert/strict'
import {
  clearGridCsrfCache,
  fetchGridInfo,
  fetchGridStats,
  fetchGridToday,
  giveUpGrid,
  resetGridSessionRefreshGuard,
  submitGridGuess,
} from './grid.js'
import {
  clearWordleCsrfCache,
  fetchWordleInfo,
  fetchWordleToday,
  resetWordleSessionRefreshGuard,
} from './wordle.js'
import {
  fetchCurrentGame,
  fetchGuessInfo,
  fetchGuessLeaderboard,
  resetPlayerGuessSessionRefreshGuard,
} from './playerGuess.js'
import {
  isGridFeatureUnavailableStatus,
  resolveGridHubState,
} from '../minigame/grid.js'

function mockWindowAndFetch(handler) {
  const prevFetch = globalThis.fetch
  const prevWindow = globalThis.window
  const refreshEvents = []
  const calls = []

  globalThis.window = {
    dispatchEvent(event) {
      if (event?.type === 'prismaxi-session-refresh') refreshEvents.push(event)
      return true
    },
  }
  globalThis.fetch = async (url, options = {}) => {
    calls.push({ url: String(url), options })
    return handler(String(url), options)
  }

  return {
    refreshEvents,
    calls,
    restore() {
      globalThis.fetch = prevFetch
      globalThis.window = prevWindow
    },
  }
}

function jsonResponse(status, body) {
  return {
    ok: status >= 200 && status < 300,
    status,
    async json() { return body },
  }
}

test('GET /api/minigame/grid/info returning 401/403/404 never triggers session refresh and hides Grid hub slot', async () => {
  for (const status of [401, 403, 404]) {
    clearGridCsrfCache()
    resetGridSessionRefreshGuard()
    const env = mockWindowAndFetch(() => jsonResponse(status, { code: 'AUTH_REQUIRED', message: 'Unauthorized' }))
    try {
      await assert.rejects(() => fetchGridInfo(), err => err.status === status)
      assert.equal(env.refreshEvents.length, 0, `Status ${status} on /info must NOT trigger prismaxi-session-refresh`)
      assert.equal(env.calls.length, 1, `Status ${status} on /info must NOT retry`)
      assert.equal(env.calls[0].options.credentials, 'omit')
      assert.equal(isGridFeatureUnavailableStatus(status), true)

      // Hub hides Grid card even if localStorage previously cached enabled=true
      const hubState = resolveGridHubState({
        infoStatus: 'disabled',
        cachedInfo: { enabled: true, puzzleNumber: 1, date: '2026-12-01' },
        infoData: null,
      })
      assert.equal(hubState.mode, 'hidden')
    } finally {
      env.restore()
    }
  }
})

test('Authenticated grid endpoints trigger session refresh at most once per operation and stop if still failing', async () => {
  clearGridCsrfCache()
  resetGridSessionRefreshGuard()
  const env = mockWindowAndFetch((url) => {
    if (url === '/api/auth/csrf') return jsonResponse(200, { headerName: 'X-CSRF-TOKEN', token: 'tok' })
    return jsonResponse(401, { code: 'AUTH_REQUIRED', message: 'Unauthorized' })
  })
  try {
    // 1st call to /today -> refreshes session once
    await assert.rejects(() => fetchGridToday(101), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 1)

    // 2nd call to /today after failed refresh -> stops, does NOT dispatch refresh again
    await assert.rejects(() => fetchGridToday(101), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 1)

    // Other authenticated endpoints also refresh at most once each
    await assert.rejects(() => submitGridGuess(101, 10), err => err.status === 401)
    await assert.rejects(() => submitGridGuess(101, 10), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 2)

    await assert.rejects(() => giveUpGrid(101), err => err.status === 401)
    await assert.rejects(() => giveUpGrid(101), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 3)

    await assert.rejects(() => fetchGridStats(101), err => err.status === 401)
    await assert.rejects(() => fetchGridStats(101), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 4)
  } finally {
    env.restore()
  }
})

test('Wordle and PlayerGuess public endpoints never refresh session and authenticated endpoints refresh at most once', async () => {
  clearWordleCsrfCache()
  resetWordleSessionRefreshGuard()
  resetPlayerGuessSessionRefreshGuard()

  const env = mockWindowAndFetch(() => jsonResponse(401, { code: 'AUTH_REQUIRED', message: 'Unauthorized' }))
  try {
    await assert.rejects(() => fetchWordleInfo(), err => err.status === 401)
    await assert.rejects(() => fetchGuessInfo(), err => err.status === 401)
    await assert.rejects(() => fetchGuessLeaderboard(0), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 0, 'Public endpoints must never dispatch session refresh')

    await assert.rejects(() => fetchWordleToday(101), err => err.status === 401)
    await assert.rejects(() => fetchWordleToday(101), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 1, 'Wordle /today must refresh at most once')

    await assert.rejects(() => fetchCurrentGame(101, 'DAILY'), err => err.status === 401)
    await assert.rejects(() => fetchCurrentGame(101, 'DAILY'), err => err.status === 401)
    assert.equal(env.refreshEvents.length, 2, 'PlayerGuess /daily/current must refresh at most once')
  } finally {
    env.restore()
  }
})
