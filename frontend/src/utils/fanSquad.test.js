import test from 'node:test'
import assert from 'node:assert/strict'
import { fanSquad } from './fanSquad.js'

// 11 verified starters and 4 used substitutes, no formation: starters go in columns by position group.
const positions = ['G', 'D', 'D', 'D', 'D', 'M', 'M', 'M', 'F', 'F', 'F']
const starters = positions.map((position, index) => ({ playerId: index + 1, position, participationStatus: 'PLAYED', minutes: 90 }))
const subs = [
  { playerId: 20, position: 'M', participationStatus: 'PLAYED', minutes: 5 },
  { playerId: 21, position: 'F', participationStatus: 'PLAYED', minutes: 30 },
  { playerId: 22, position: 'D', participationStatus: 'PLAYED', minutes: null },
  { playerId: 23, position: 'M', participationStatus: 'PLAYED', minutes: 12 },
]
const players = [...starters, ...subs]
const lineup = {
  startersStatus: 'VERIFIED',
  players: players.map(player => ({ playerId: player.playerId, role: player.playerId < 20 ? 'STARTER' : 'SUB_USED' })),
}

test('bench is sorted by minutes, players who cannot be rated last', () => {
  const ratable = [...starters.map(player => player.playerId), 21, 22, 23]
  const squad = fanSquad(players, lineup, ratable)
  assert.deepEqual(squad.bench.map(entry => entry.player.playerId), [21, 23, 22, 20])
  // Keyboard order follows the same bench order and skips the unratable sub.
  assert.deepEqual(squad.order.slice(-3), [21, 23, 22])
})

test('bench minutes can come from a custom reader', () => {
  const squad = fanSquad(players, lineup, [20, 21, 22, 23], player => (player.playerId === 22 ? 80 : player.minutes))
  assert.deepEqual(squad.bench.map(entry => entry.player.playerId), [22, 21, 23, 20])
})

test('a name goes above the disc only when the next line has a player at the same height', () => {
  const squad = fanSquad(players, lineup, [])
  const up = squad.starters.filter(entry => entry.labelUp)
  // Columns 4 D / 3 M / 3 F: the middle M (column 2, odd) is level with nobody in D, but each M is level with an F.
  assert.ok(up.length > 0)
  assert.ok(up.every(entry => entry.row % 2 === 1))
  const keeper = squad.starters.find(entry => entry.player.playerId === 1)
  assert.equal(keeper.labelUp, false)
})

test('a provisional lineup with a missing starter (empty pitch slot) still builds, without a null player', () => {
  const seasonPositions = ['GK', 'LB', 'CB', 'CB', 'RB', 'CM', 'CM', 'LW', 'CAM', 'RW'] // the striker is missing
  const ten = seasonPositions.map((position, index) => ({ playerId: index + 1, position: index ? 'M' : 'G',
    participationStatus: 'PLAYED', minutes: 60 }))
  const partialLineup = {
    formation: '4-2-3-1',
    formationSource: 'CLUB_USUAL',
    startersStatus: 'PENDING_FPL',
    players: ten.map((player, index) => ({ playerId: player.playerId, role: 'STARTER', seasonPosition: seasonPositions[index] })),
  }
  const squad = fanSquad(ten, partialLineup, ten.map(player => player.playerId))
  assert.equal(squad.starters.length, 10)
  assert.ok(squad.starters.every(entry => entry.player && Number.isInteger(entry.player.playerId)))
  assert.equal(squad.order.length, 10)
})
