import test from 'node:test'
import assert from 'node:assert/strict'
import { createFeaturedLivePoller, featuredLiveNeeded } from './clubFeaturedLive.js'
import { clubLiveMatchDisplay } from './clubView.js'

const KICKOFF = '2026-12-30T20:15:00Z'
const at = (iso) => Date.parse(iso)
const match = (status = 'SCHEDULED', homeGoals = null, awayGoals = null, id = 718) => ({
  id, matchweek: 18, homeClubId: 57, awayClubId: 61, homeClub: 'Ipswich Town FC', awayClub: 'Chelsea FC',
  date: '2026-12-30', kickoffUtc: KICKOFF, status, homeGoals, awayGoals,
})
const liveState = (extra = {}) => ({ fixtureId: 718, status: 'LIVE', minute: 78, homeScore: 0, awayScore: 4,
  goals: [], assists: [], redCards: [], updatedAt: '2026-12-30T21:50:00Z', ...extra })

/** A poller on a fake clock and timer; flush() lets the fetch promise chain finish. */
function harness({ nowIso, list = [liveState()], visible = true, fail = false } = {}) {
  const calls = []
  const states = []
  let tick = null
  let cleared = false
  const env = { now: at(nowIso), visible, list, fail }
  const poller = createFeaturedLivePoller({
    fetchList: (signal) => {
      calls.push(signal)
      return env.fail ? Promise.reject(new Error('offline')) : Promise.resolve(env.list)
    },
    onLiveState: (fixtureId, state) => states.push({ fixtureId, state }),
    now: () => env.now,
    isVisible: () => env.visible,
    setIntervalFn: (fn) => { tick = fn; return 1 },
    clearIntervalFn: () => { cleared = true },
  })
  const flush = () => new Promise((resolve) => setTimeout(resolve, 0))
  return { poller, calls, states, env, flush, tick: () => tick(), cleared: () => cleared }
}

test('the live window: DB LIVE, or 5 minutes before to 4 hours after kickoff; never once FINISHED', () => {
  assert.equal(featuredLiveNeeded(match(), at('2026-12-30T20:09:59Z')), false)
  assert.equal(featuredLiveNeeded(match(), at('2026-12-30T20:10:00Z')), true)
  assert.equal(featuredLiveNeeded(match(), at('2027-01-01T00:15:00Z')), false)
  assert.equal(featuredLiveNeeded(match(), at('2026-12-31T00:15:00Z')), true)
  assert.equal(featuredLiveNeeded(match('LIVE'), at('2026-12-31T09:00:00Z')), true, 'DB LIVE at any time')
  assert.equal(featuredLiveNeeded(match('FINISHED'), at('2026-12-30T21:00:00Z')), false)
  assert.equal(featuredLiveNeeded(null), false)
})

test('far from kickoff nothing is requested, also on later ticks', async () => {
  const h = harness({ nowIso: '2026-12-29T10:00:00Z' })
  h.poller.update(match())
  h.tick(); h.tick()
  await h.flush()
  assert.equal(h.calls.length, 0)
})

test('near kickoff it loads at once, then once per tick; a hidden tab loads nothing', async () => {
  const h = harness({ nowIso: '2026-12-30T21:50:00Z' })
  h.poller.update(match('LIVE', 0, 3))
  await h.flush()
  assert.equal(h.calls.length, 1, 'loaded immediately')
  assert.deepEqual(h.states.at(-1), { fixtureId: 718, state: liveState() })
  h.tick(); await h.flush()
  assert.equal(h.calls.length, 2)
  h.env.visible = false
  h.tick(); h.tick(); await h.flush()
  assert.equal(h.calls.length, 2, 'hidden tab: no request')
  h.env.visible = true
  h.tick(); await h.flush()
  assert.equal(h.calls.length, 3)
})

test('a network error keeps the last live state', async () => {
  const h = harness({ nowIso: '2026-12-30T21:50:00Z' })
  h.poller.update(match('LIVE'))
  await h.flush()
  const before = h.states.length
  h.env.fail = true
  h.tick(); await h.flush()
  assert.equal(h.states.length, before, 'nothing replaced the last state')
})

test('it stops when the match is FINISHED in the DB, when the match changes, and on stop()', async () => {
  const h = harness({ nowIso: '2026-12-30T21:50:00Z' })
  h.poller.update(match('LIVE'))
  await h.flush()
  h.poller.update(match('FINISHED', 0, 4))
  h.tick(); await h.flush()
  assert.equal(h.calls.length, 1, 'FINISHED: no more requests')

  h.poller.update({ ...match('SCHEDULED', null, null, 999), kickoffUtc: '2027-01-09T15:00:00Z' }) // another club: another match
  assert.deepEqual(h.states.at(-1), { fixtureId: 999, state: null }, 'old live state dropped')
  h.poller.stop()
  assert.equal(h.cleared(), true)
  h.tick(); await h.flush()
  assert.equal(h.calls.length, 1)
})

test('box content: DB 0-3 LIVE with live 0-4 LIVE, live FT, or no live data', () => {
  const nowMs = at('2026-12-30T21:50:00Z')
  const db = match('LIVE', 0, 3)
  assert.deepEqual(clubLiveMatchDisplay(db, liveState(), nowMs), { tone: 'live', label: "Đang đá 78'", score: '0–4' })
  assert.deepEqual(clubLiveMatchDisplay(db, liveState({ status: 'FT', minute: 90 }), nowMs),
    { tone: 'ft', label: 'Kết thúc', score: '0–4' })
  assert.deepEqual(clubLiveMatchDisplay(db, null, nowMs), { tone: 'live', label: 'Đang diễn ra', score: '0–3' })
  assert.equal(clubLiveMatchDisplay(db, liveState({ minute: 45, halftime: true }), nowMs).label, 'Nghỉ giữa hiệp')
})
