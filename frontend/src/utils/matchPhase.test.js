import test from 'node:test'
import assert from 'node:assert/strict'
import { matchPhase } from './matchPhase.js'
import { matchStatusMeta } from './matchStatus.js'
import { isMatchDone, isMatchLiveNow } from './matchView.js'
import { resolveMatchDisplay } from './liveScores.js'
import { clubLiveMatchDisplay, clubMatches } from './clubView.js'
import { featuredLiveNeeded } from './clubFeaturedLive.js'
import { homeFixturePreview } from './homeView.js'

const DB_STATUSES = ['SCHEDULED', 'TIMED', 'LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT',
  'FINISHED', 'AWARDED', 'POSTPONED', 'CANCELLED', 'SUSPENDED']
const LIVE_KINDS = [null, 'PRE', 'LIVE', 'FT']
const NOW = Date.parse('2026-12-30T21:50:00Z')

const liveOf = (kind, extra = {}) => kind == null ? null : ({
  fixtureId: 718, status: kind, minute: kind === 'PRE' ? 0 : kind === 'FT' ? 90 : 78,
  homeScore: kind === 'PRE' ? null : 0, awayScore: kind === 'PRE' ? null : 3,
  goals: [], assists: [], redCards: [], updatedAt: '2026-12-30T21:50:00Z', ...extra,
})

function expectedPhase(status, kind) {
  if (status === 'FINISHED' || status === 'AWARDED' || kind === 'FT') return 'finished'
  if (['POSTPONED', 'CANCELLED', 'SUSPENDED'].includes(status)) return 'other'
  if (kind === 'LIVE' || ['LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT'].includes(status)) return 'live'
  return 'upcoming'
}

test('matchPhase covers every DB status with no live data, PRE, LIVE and FT', () => {
  for (const status of DB_STATUSES) {
    for (const kind of LIVE_KINDS) {
      assert.equal(matchPhase(status, liveOf(kind)), expectedPhase(status, kind), `${status} + ${kind}`)
    }
  }
  assert.equal(matchPhase(undefined, null), 'upcoming')
})

test('status badge, live/done checks, score display and club box agree with matchPhase for the same match', () => {
  for (const status of DB_STATUSES) {
    for (const kind of LIVE_KINDS) {
      const match = { id: 718, status, homeGoals: 0, awayGoals: 4 }
      const liveState = liveOf(kind)
      const phase = matchPhase(status, liveState)
      const label = `${status} + ${kind}`
      const meta = matchStatusMeta(status, liveState, NOW)
      assert.equal(meta.isLive, phase === 'live', label)
      assert.equal(meta.tone === 'live', phase === 'live', label)
      if (phase === 'finished') {
        assert.equal(meta.label, status === 'AWARDED' ? 'Kết quả xử lý' : 'Kết thúc', label)
      }
      const byFixture = liveState ? { 718: liveState } : null
      assert.equal(isMatchLiveNow(match, byFixture), phase === 'live', label)
      assert.equal(isMatchDone(match, byFixture), phase === 'finished', label)
      const display = resolveMatchDisplay(match, liveState, { nowMs: NOW })
      assert.equal(display.isLive, phase === 'live' && kind === 'LIVE', label)
      const box = clubLiveMatchDisplay(match, liveState, NOW)
      if (phase === 'live') assert.equal(box?.tone, 'live', label)
      else if (phase === 'finished' && (kind === 'LIVE' || kind === 'FT')) assert.equal(box?.tone, 'ft', label)
      else assert.equal(box, null, label)
    }
  }
})

test('DB FINISHED with live data still LIVE: finished everywhere, with the football-data score', () => {
  const match = { id: 718, status: 'FINISHED', homeGoals: 0, awayGoals: 4 }
  const liveState = liveOf('LIVE', { minute: 90 })
  assert.deepEqual(matchStatusMeta('FINISHED', liveState, NOW), { tone: 'done', label: 'Kết thúc', isLive: false })
  const display = resolveMatchDisplay(match, liveState, { nowMs: NOW })
  assert.equal(display.homeGoals, 0)
  assert.equal(display.awayGoals, 4)
  assert.equal(display.isLive, false)
  assert.equal(display.badgeText, 'Kết thúc')
  assert.deepEqual(clubLiveMatchDisplay(match, liveState, NOW), { tone: 'ft', label: 'Kết thúc', score: '0–4' })
  // live FT and DB FINISHED with different scores: football-data wins.
  assert.deepEqual(clubLiveMatchDisplay(match, liveOf('FT'), NOW), { tone: 'ft', label: 'Kết thúc', score: '0–4' })
})

test('live FT while the DB still says LIVE keeps the live score until football-data catches up', () => {
  const match = { id: 718, status: 'LIVE', homeGoals: 0, awayGoals: 3 }
  assert.deepEqual(clubLiveMatchDisplay(match, liveOf('FT', { awayScore: 4 }), NOW),
    { tone: 'ft', label: 'Kết thúc', score: '0–4' })
  assert.deepEqual(clubLiveMatchDisplay(match, null, NOW), { tone: 'live', label: 'Đang diễn ra', score: '0–3' })
})

test('the featured box loads live data for any in-play DB status and never for finished or postponed matches', () => {
  const far = { id: 1, kickoffUtc: '2027-03-01T15:00:00Z', date: '2027-03-01' }
  assert.equal(featuredLiveNeeded({ ...far, status: 'IN_PLAY' }, NOW), true)
  assert.equal(featuredLiveNeeded({ ...far, status: 'PAUSED' }, NOW), true)
  const near = { id: 1, kickoffUtc: '2026-12-30T21:00:00Z', date: '2026-12-30' }
  assert.equal(featuredLiveNeeded({ ...near, status: 'SCHEDULED' }, NOW), true)
  assert.equal(featuredLiveNeeded({ ...near, status: 'AWARDED' }, NOW), false)
  assert.equal(featuredLiveNeeded({ ...near, status: 'POSTPONED' }, NOW), false)
})

// 23:30 Vietnam time on 30/12 is 16:30 UTC; 00:30 on 31/12 is 17:30 UTC.
const lateMatch = (status) => ({ id: 900, matchweek: 18, homeClubId: 61, awayClubId: 57,
  homeClub: 'Chelsea FC', awayClub: 'Ipswich Town FC', date: '2026-12-30', kickoffUtc: '2026-12-30T16:30:00Z',
  status, homeGoals: status === 'SCHEDULED' ? null : 1, awayGoals: status === 'SCHEDULED' ? null : 0 })
const laterMatch = { id: 901, matchweek: 19, homeClubId: 61, awayClubId: 64, homeClub: 'Chelsea FC',
  awayClub: 'Liverpool FC', date: '2027-01-03', kickoffUtc: '2027-01-03T16:30:00Z', status: 'SCHEDULED',
  homeGoals: null, awayGoals: null }
const AFTER_MIDNIGHT = Date.parse('2026-12-30T17:30:00Z')

test('a 23:30 match in play is still the first "Trận kế tiếp" at 00:30 the next day', () => {
  const { soon } = clubMatches([laterMatch, lateMatch('LIVE')], 61, '2026-12-31', 2026, AFTER_MIDNIGHT)
  assert.deepEqual(soon.map((match) => match.id), [900, 901])
  // Not yet marked in play by football-data (kicked off an hour ago): still kept, still first.
  const pending = clubMatches([laterMatch, lateMatch('SCHEDULED')], 61, '2026-12-31', 2026, AFTER_MIDNIGHT)
  assert.deepEqual(pending.soon.map((match) => match.id), [900, 901])
  // Once finished it leaves "soon" and becomes the previous match.
  const done = clubMatches([laterMatch, lateMatch('FINISHED')], 61, '2026-12-31', 2026, AFTER_MIDNIGHT)
  assert.deepEqual(done.soon.map((match) => match.id), [901])
  assert.equal(done.done[0].id, 900)
  // An old SCHEDULED match far in the past (never updated) does not come back.
  const stale = clubMatches([laterMatch, lateMatch('SCHEDULED')], 61, '2026-12-31', 2026,
    Date.parse('2026-12-31T02:00:00Z'))
  assert.deepEqual(stale.soon.map((match) => match.id), [901])
})

test('an in-play match comes first in soon even when an earlier-dated match is scheduled', () => {
  const earlier = { ...laterMatch, id: 902, date: '2026-12-31', kickoffUtc: '2026-12-31T12:00:00Z' }
  const live = { ...lateMatch('LIVE'), date: '2026-12-31', kickoffUtc: '2026-12-31T14:00:00Z' }
  const { soon } = clubMatches([earlier, live], 61, '2026-12-31', 2026, Date.parse('2026-12-31T14:30:00Z'))
  assert.equal(soon[0].id, 900)
})

test('the home fixture preview keeps the week of a match still in play after midnight', () => {
  const nextWeek = { ...laterMatch, homeClubId: 70, awayClubId: 71 }
  const result = homeFixturePreview([lateMatch('LIVE'), nextWeek], '2026-12-31')
  assert.equal(result.week, 18)
  assert.equal(result.mode, 'upcoming')
})
