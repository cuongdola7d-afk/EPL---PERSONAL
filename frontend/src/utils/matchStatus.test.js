import test from 'node:test'
import assert from 'node:assert/strict'
import { matchStatusMeta } from './matchStatus.js'

const NOW = Date.parse('2026-12-30T20:30:00Z')
const LIVE_67 = { fixtureId: 209, status: 'LIVE', minute: 67, homeScore: 1, awayScore: 0 }
const FULL_TIME = { fixtureId: 209, status: 'FT', minute: 90, homeScore: 2, awayScore: 1 }

test('live FT wins over a DB status still in play (football-data syncs every 10 minutes)', () => {
  for (const status of ['LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT']) {
    for (const detail of [false, true]) {
      assert.deepEqual(matchStatusMeta(status, FULL_TIME, NOW, { detail }),
        { tone: 'done', label: 'Kết thúc', isLive: false }, `${status} detail=${detail}`)
    }
  }
})

test('a DB FINISHED match with live FT is still "Kết thúc"', () => {
  assert.deepEqual(matchStatusMeta('FINISHED', FULL_TIME, NOW), { tone: 'done', label: 'Kết thúc', isLive: false })
  assert.deepEqual(matchStatusMeta('FINISHED', null, NOW), { tone: 'done', label: 'Kết thúc', isLive: false })
})

test('a DB LIVE match without live data still shows "Đang đá" with the live dot', () => {
  assert.deepEqual(matchStatusMeta('LIVE', null, NOW), { tone: 'live', label: 'Đang đá', isLive: true })
  assert.deepEqual(matchStatusMeta('LIVE', null, NOW, { detail: true }), { tone: 'live', label: 'Trực tiếp', isLive: true })
})

test('a DB LIVE match with live LIVE still shows the minute', () => {
  const card = matchStatusMeta('LIVE', LIVE_67, NOW)
  assert.equal(card.tone, 'live')
  assert.equal(card.isLive, true)
  assert.match(card.label, /^Đang đá \d+/)
  assert.match(matchStatusMeta('LIVE', LIVE_67, NOW, { detail: true }).label, /^Trực tiếp \d+/)
})
