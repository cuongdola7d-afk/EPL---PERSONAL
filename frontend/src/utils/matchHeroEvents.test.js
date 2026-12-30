import test from 'node:test'
import assert from 'node:assert/strict'
import { buildHeroRedCards, isProvisionalSubOut } from './matchHeroEvents.js'
import { shortPlayerName } from './matchView.js'

const player = (playerId, playerName, extra = {}) => ({ playerId, playerName, goals: 0, redCards: 0, ...extra })

test('live red cards: home, away and both sides, with the live minute and the short name', () => {
  const home = { redCards: [{ playerId: 7, side: 'home', playerName: 'Tyrone Mings', count: 1, approxMinute: 41 }] }
  assert.deepEqual(buildHeroRedCards({ liveState: home, formatName: shortPlayerName }),
    { home: [{ key: 'home:7', playerName: 'Tyrone Mings', text: "T. Mings 41'" }], away: [] })

  const away = { redCards: [{ playerId: 9, side: 'away', playerName: 'Morgan Gibbs-White', count: 1, approxMinute: 77 }] }
  assert.deepEqual(buildHeroRedCards({ liveState: away, formatName: shortPlayerName }).away,
    [{ key: 'away:9', playerName: 'Morgan Gibbs-White', text: "M. Gibbs-White 77'" }])

  const both = buildHeroRedCards({ liveState: { redCards: [...home.redCards, ...away.redCards] } })
  assert.equal(both.home.length, 1)
  assert.equal(both.away.length, 1)
})

test('a 0-0 match with a red card still has its red card (no goals needed)', () => {
  const cards = buildHeroRedCards({
    liveState: { homeScore: 0, awayScore: 0, goals: [], redCards: [{ playerId: 3, side: 'away', playerName: 'Ben White', approxMinute: 12 }] },
  })
  assert.deepEqual(cards.away.map((card) => card.text), ["Ben White 12'"])
})

test('without live data the players with a red card are listed without a minute, never guessed', () => {
  const cards = buildHeroRedCards({
    homePlayers: [player(1, 'Tyrone Mings', { redCards: 1, minutes: 41 }), player(2, 'Ollie Watkins', { goals: 1 })],
    awayPlayers: [player(3, 'Ben White', { redCards: 1, minutes: 70 })],
    formatName: shortPlayerName,
  })
  assert.deepEqual(cards, {
    home: [{ key: 'home:1', playerName: 'Tyrone Mings', text: 'T. Mings' }],
    away: [{ key: 'away:3', playerName: 'Ben White', text: 'B. White' }],
  })
})

test('a verified inferred red card counts; one entry per player; no red card leaves nothing', () => {
  const inferred = player(5, 'Ben White', { redCards: null, inferred: { redCards: 1 } })
  assert.equal(buildHeroRedCards({ awayPlayers: [inferred], evidenceStatus: 'VERIFIED' }).away.length, 1)
  assert.equal(buildHeroRedCards({ awayPlayers: [inferred], evidenceStatus: 'PENDING' }), null)

  const twice = { redCards: [
    { playerId: 7, side: 'home', playerName: 'Tyrone Mings', approxMinute: 41 },
    { playerId: 7, side: 'home', playerName: 'Tyrone Mings', approxMinute: 41 },
  ] }
  assert.equal(buildHeroRedCards({ liveState: twice }).home.length, 1)

  assert.equal(buildHeroRedCards({ homePlayers: [player(1, 'A B')], awayPlayers: [player(2, 'C D')] }), null)
  assert.equal(buildHeroRedCards({ liveState: { redCards: [] }, homePlayers: [player(1, 'A B', { redCards: 1 })] }), null,
    'with live data, live data decides')
})

test('a sent-off starter gets no sub-out arrow; a substituted starter still does', () => {
  const base = { isProvisional: true, minutes: 39, teamMaxMinutes: 90 }
  assert.equal(isProvisionalSubOut({ ...base, player: player(1, 'Tyrone Mings', { redCards: 1 }) }), false)
  assert.equal(isProvisionalSubOut({ ...base, player: player(2, 'Ollie Watkins') }), true)
  assert.equal(isProvisionalSubOut({ ...base, player: player(2, 'Ollie Watkins'), isProvisional: false }), false)
  assert.equal(isProvisionalSubOut({ ...base, player: player(2, 'Ollie Watkins', { substitutionOutMinute: 39 }) }), false)
  assert.equal(isProvisionalSubOut({ ...base, minutes: 90, player: player(2, 'Ollie Watkins') }), false)
})
