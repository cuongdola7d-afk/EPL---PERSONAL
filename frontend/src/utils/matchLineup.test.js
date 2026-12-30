import test from 'node:test'
import assert from 'node:assert/strict'
import { formationLines, matchLineup, showLineupWaitHint } from './matchLineup.js'

function sample(formation, formationSource = 'FIXTURE', startId = 1) {
  const lines = formationLines(formation)
  const slots = lines.flatMap((count, rowIndex) => Array.from({ length: count }, (_, slotIndex) => ({ rowIndex, slotIndex })))
  const players = Array.from({ length: 13 }, (_, index) => ({ playerId: startId + index, playerName: `Player ${startId + index}`,
    participationStatus: index === 12 ? 'DID_NOT_PLAY' : 'PLAYED', position: index === 0 ? 'G' : 'M',
    minutes: index === 11 ? 90 : null, rating: index === 11 ? '10.0' : null, yellowCards: index === 2 ? 1 : null }))
  const metadata = players.map((player, index) => ({ playerId: player.playerId, role: index < 11 ? 'STARTER' : index === 11 ? 'SUB_USED' : 'SUB_UNUSED',
    matchPosition: formationSource === 'FIXTURE' && index < 11 ? index === 0 ? 'GK' : 'CM' : null,
    rowIndex: formationSource === 'FIXTURE' && index < 11 ? slots[index].rowIndex : null,
    slotIndex: formationSource === 'FIXTURE' && index < 11 ? slots[index].slotIndex : null,
    seasonPosition: index >= 11 ? 'CM' : index === 0 ? 'GK' : slots[index].rowIndex === 1 ?
      lines[1] >= 4 && slots[index].slotIndex === 0 ? 'LB' : lines[1] >= 4 && slots[index].slotIndex === lines[1] - 1 ? 'RB' : 'CB' :
      slots[index].rowIndex === lines.length - 1 ? lines.at(-1) >= 3 && slots[index].slotIndex === 0 ? 'LW' :
        lines.at(-1) >= 3 && slots[index].slotIndex === lines.at(-1) - 1 ? 'RW' : 'ST' : 'CM', substitutionInMinute: index === 11 ? 65 : null,
    substitutionOutMinute: index === 2 ? 65 : null }))
  return { players, evidence: { formation, formationSource, startersStatus: 'VERIFIED', players: metadata } }
}

test('two teams use independent formations and halves, with fixture positions before season positions', () => {
  const home = sample('4-2-3-1'), away = sample('3-4-2-1', 'CLUB_DEFAULT', 101)
  const left = matchLineup(home.players, home.evidence, 'home'), right = matchLineup(away.players, away.evidence, 'away')
  assert.equal(left.positionSource, 'MATCH'); assert.equal(right.positionSource, 'ILLUSTRATION')
  assert.deepEqual(formationLines(left.formation), [1, 4, 2, 3, 1]); assert.deepEqual(formationLines(right.formation), [1, 3, 4, 2, 1])
  for (const team of [left, right]) {
    assert.equal(team.nodes.length, 11); assert.equal(new Set(team.nodes.map(node => node.player.playerId)).size, 11)
    assert.equal(team.substitutes.length, 1); assert.equal(team.bench.length, 1)
    assert.ok(team.nodes.every(node => node.player.role === 'STARTER' && node.y > 0 && node.y < 100))
    const counts = formationLines(team.formation)
    assert.deepEqual(counts.map((_, row) => team.nodes.filter(node => node.rowIndex === row).length), counts)
  }
  assert.ok(left.nodes.every(node => node.x > 0 && node.x < 50)); assert.ok(right.nodes.every(node => node.x > 50 && node.x < 100))
  assert.equal(left.nodes[2].player.yellowCards, 1); assert.equal(left.nodes[2].player.substitutionOutMinute, 65)
  assert.equal(left.substitutes[0].playerId, 12); assert.equal(left.substitutes[0].rating, '10.0')
  assert.ok(!left.nodes.some(node => node.player.playerId === 12))
})

test('missing formation or confirmed starters never generates a fake XI from minutes, rating or permissions', () => {
  const data = sample('4-3-3')
  const noRoles = matchLineup(data.players, undefined, 'home')
  assert.equal(noRoles.nodes.length, 0); assert.equal(noRoles.starters.length, 0); assert.equal(noRoles.unknown.length, 13)
  const noFormation = matchLineup(data.players, { ...data.evidence, formation: null, formationSource: 'MISSING' }, 'home')
  assert.equal(noFormation.nodes.length, 0); assert.equal(noFormation.starters.length, 11)
  const wrong = structuredClone(data.evidence); wrong.players[1].playerId = wrong.players[0].playerId
  assert.equal(matchLineup(data.players, wrong, 'home').nodes.length, 0)
})

test('partial fixture coordinates are retained while remaining nodes are explicitly illustrative', () => {
  const data = sample('4-1-4-1')
  for (const player of data.evidence.players.slice(1)) { player.rowIndex = null; player.slotIndex = null; player.matchPosition = null }
  const result = matchLineup(data.players, data.evidence, 'home')
  assert.equal(result.positionSource, 'ILLUSTRATION'); assert.equal(result.nodes.length, 11)
  assert.equal(result.nodes[0].player.playerId, 1); assert.equal(result.nodes[0].positionSource, 'MATCH')
  assert.equal(result.nodes.filter(node => node.positionSource === 'MATCH').length, 1)
})

test('supports formation lines beyond Fantasy and refuses invalid counts or duplicated actual slots', () => {
  for (const formation of ['4-5-1', '5-4-1', '3-1-4-2', '3-1-3-2-1']) assert.ok(formationLines(formation))
  for (const formation of [null, '4-3-4', '4-0-6', '433']) assert.equal(formationLines(formation), null)
  const data = sample('4-3-3'); data.evidence.players[1].rowIndex = 0; data.evidence.players[1].slotIndex = 0
  const invalid = matchLineup(data.players, data.evidence, 'home')
  assert.equal(invalid.positionSource, 'INVALID'); assert.equal(invalid.nodes.length, 0)
})

test('three defenders keep a left back on the left midfield flank and use saved wing positions', () => {
  const data = sample('3-4-3', 'CLUB_DEFAULT')
  const positions = ['GK', 'CB', 'CB', 'CB', 'CM', 'RM', 'CAM', 'CM', 'CAM', 'ST', 'LB']
  data.evidence.players.slice(0, 11).forEach((player, index) => {
    player.seasonPosition = positions[index]
    player.seasonEligiblePositions = index === 6 ? ['CAM', 'RW'] : index === 8 ? ['CAM', 'LW'] : [positions[index]]
  })
  const snapshot = structuredClone(data)
  for (const side of ['home', 'away']) {
    const result = matchLineup(data.players, data.evidence, side)
    assert.equal(result.nodes.length, 11)
    assert.equal(new Set(result.nodes.map(node => node.player.playerId)).size, 11)
    const byId = id => result.nodes.find(node => node.player.playerId === id)
    assert.equal(byId(11).layoutPosition, 'LM'); assert.equal(byId(11).rowIndex, 2)
    assert.equal(byId(11).y, side === 'home' ? 20 : 80)
    assert.equal(byId(11).player.seasonPosition, 'LB'); assert.equal(byId(11).positionSource, 'ILLUSTRATION')
    assert.equal(byId(6).layoutPosition, 'RM')
    assert.equal(byId(7).layoutPosition, 'RW'); assert.equal(byId(9).layoutPosition, 'LW')
    assert.equal(byId(10).layoutPosition, 'ST')
    assert.ok(result.nodes.filter(node => node.rowIndex === 1).every(node => node.player.seasonPosition === 'CB'))
    assert.equal(byId(3).player.yellowCards, 1); assert.equal(byId(3).player.substitutionOutMinute, 65)
    assert.deepEqual(matchLineup([...data.players].reverse(), { ...data.evidence, players: [...data.evidence.players].reverse() }, side).nodes, result.nodes)
  }
  assert.deepEqual(data, snapshot)
})

test('a stored secondary position can fill a missing right back; missing positions keep the confirmed XI off the pitch', () => {
  const data = sample('4-2-3-1', 'CLUB_DEFAULT')
  const rightBack = data.evidence.players[4]
  rightBack.seasonPosition = 'CM'; rightBack.seasonEligiblePositions = ['CM', 'RB']
  const result = matchLineup(data.players, data.evidence, 'home')
  assert.equal(result.nodes.length, 11)
  assert.equal(result.nodes.find(node => node.player.playerId === rightBack.playerId).layoutPosition, 'RB')
  rightBack.seasonEligiblePositions = ['CM']
  const missing = matchLineup(data.players, data.evidence, 'home')
  assert.equal(missing.positionSource, 'INSUFFICIENT_POSITIONS')
  assert.equal(missing.nodes.length, 0); assert.equal(missing.starters.length, 11)
  assert.equal(missing.substitutes.length, 1); assert.equal(missing.bench.length, 1)
})

test('verified match position and coordinates override a conflicting season position', () => {
  const data = sample('4-3-3')
  const winger = data.evidence.players[10]
  Object.assign(winger, { matchPosition: 'RW', seasonPosition: 'LB', seasonEligiblePositions: ['LB', 'LM'] })
  const result = matchLineup(data.players, data.evidence, 'away')
  const node = result.nodes.find(node => node.player.playerId === winger.playerId)
  assert.equal(result.positionSource, 'MATCH'); assert.equal(node.positionSource, 'MATCH')
  assert.equal(node.layoutPosition, 'RW'); assert.equal(node.player.matchPosition, 'RW')
  assert.equal(node.player.seasonPosition, 'LB'); assert.equal(node.y, 25)
})

test('formation slot labels stay consistent while actual and season position metadata are preserved', () => {
  const expected = {
    '4-2-3-1': ['GK', 'LB', 'CB', 'CB', 'RB', 'CM', 'CM', 'LW', 'CAM', 'RW', 'ST'],
    '5-4-1': ['GK', 'LB', 'CB', 'CB', 'CB', 'RB', 'LM', 'CM', 'CM', 'RM', 'ST'],
    '3-4-3': ['GK', 'CB', 'CB', 'CB', 'LM', 'CM', 'CM', 'RM', 'LW', 'ST', 'RW'],
  }
  for (const [formation, labels] of Object.entries(expected)) {
    const data = sample(formation)
    const before = structuredClone(data)
    for (const side of ['home', 'away']) {
      const result = matchLineup(data.players, data.evidence, side)
      assert.deepEqual(result.nodes.map(node => node.layoutPosition), labels)
      assert.equal(result.positionSource, 'MATCH')
      assert.equal(result.nodes.at(-1).player.matchPosition, 'CM')
    }
    assert.deepEqual(data, before)
  }
})

test('PROVISIONAL lineup places 11 starters and SUB_USED without requiring SUB_UNUSED', () => {
  const data = sample('4-2-3-1', 'CLUB_DEFAULT')
  const playedOnly = data.players.slice(0, 12)
  const provMeta = data.evidence.players.slice(0, 12).map((player) => ({
    ...player,
    matchPosition: null,
    rowIndex: null,
    slotIndex: null,
    substitutionInMinute: null,
    substitutionOutMinute: null,
  }))
  const provEvidence = {
    formation: '4-2-3-1',
    formationSource: 'CLUB_USUAL',
    startersStatus: 'PROVISIONAL',
    players: provMeta,
  }
  const result = matchLineup(playedOnly, provEvidence, 'home')
  assert.equal(result.startersStatus, 'PROVISIONAL')
  assert.equal(result.formation, '4-2-3-1')
  assert.equal(result.formationSource, 'CLUB_USUAL')
  assert.equal(result.positionSource, 'ILLUSTRATION')
  assert.equal(result.nodes.length, 11)
  assert.equal(result.starters.length, 11)
  assert.equal(result.substitutes.length, 1)
  assert.equal(result.bench.length, 0)
  assert.equal(result.unknown.length, 0)
})

test('PENDING_FPL returns waiting status and unassignable PROVISIONAL reports INSUFFICIENT_POSITIONS', () => {
  const data = sample('4-2-3-1', 'CLUB_DEFAULT')
  // 8 starters: below the 9 needed for a partial pitch (9-10 with a formation are drawn, see the PARTIAL tests).
  const pending = matchLineup(data.players.slice(0, 8), {
    formation: '4-2-3-1',
    formationSource: 'CLUB_USUAL',
    startersStatus: 'PENDING_FPL',
    players: data.evidence.players.slice(0, 8),
  }, 'away')
  assert.equal(pending.startersStatus, 'PENDING_FPL')
  assert.equal(pending.nodes.length, 0)

  const badMeta = data.evidence.players.slice(0, 11).map((player) => ({
    ...player,
    matchPosition: null,
    rowIndex: null,
    slotIndex: null,
    seasonPosition: 'GK',
    seasonEligiblePositions: ['GK'],
  }))
  const insufficient = matchLineup(data.players.slice(0, 11), {
    formation: '4-2-3-1',
    formationSource: 'CLUB_USUAL',
    startersStatus: 'PROVISIONAL',
    players: badMeta,
  }, 'home')
  assert.equal(insufficient.startersStatus, 'PROVISIONAL')
  assert.equal(insufficient.positionSource, 'INSUFFICIENT_POSITIONS')
  assert.equal(insufficient.nodes.length, 0)
})

// FPL sometimes leaves one starter out: backend sends PENDING_FPL with the starters it has and the formation.
function pendingWithout(dropped, { formation = '4-2-3-1', withFormation = true, startId = 1, reverse = false } = {}) {
  const data = sample(formation, 'CLUB_DEFAULT', startId)
  const keep = (_, index) => index <= 11 && !dropped.includes(index) // starters left + the used substitute
  let players = data.players.filter(keep)
  let meta = data.evidence.players.filter(keep).map((player) => ({ ...player, matchPosition: null, rowIndex: null, slotIndex: null }))
  if (reverse) { players = [...players].reverse(); meta = [...meta].reverse() }
  return matchLineup(players, {
    formation: withFormation ? formation : null,
    formationSource: withFormation ? 'CLUB_USUAL' : 'MISSING',
    startersStatus: 'PENDING_FPL',
    players: meta,
  }, 'home')
}

const emptySlots = (team) => team.nodes.filter((node) => node.player === null)

test('PARTIAL: 10 starters without the striker in 4-2-3-1 draw the pitch with exactly one empty ST slot', () => {
  const team = pendingWithout([10]) // index 10 is the ST
  assert.equal(team.startersStatus, 'PARTIAL')
  assert.equal(team.positionSource, 'ILLUSTRATION')
  assert.equal(team.nodes.length, 11)
  assert.equal(team.starters.length, 10)
  assert.equal(team.substitutes.length, 1)
  const empty = emptySlots(team)
  assert.equal(empty.length, 1)
  assert.equal(empty[0].layoutPosition, 'ST')
  assert.equal(empty[0].role, 'ST')
  assert.ok(Number.isFinite(empty[0].x) && Number.isFinite(empty[0].y))
})

test('PARTIAL: a missing goalkeeper leaves the GK slot empty and nobody is put in goal', () => {
  const team = pendingWithout([0])
  assert.equal(team.startersStatus, 'PARTIAL')
  const empty = emptySlots(team)
  assert.deepEqual(empty.map((node) => node.layoutPosition), ['GK'])
  assert.equal(team.nodes.find((node) => node.role === 'GK').player, null)
})

test('PARTIAL: 9 starters give two empty slots; 8 starters or no formation keep waiting for FPL', () => {
  const nine = pendingWithout([10, 3])
  assert.equal(nine.startersStatus, 'PARTIAL')
  assert.equal(emptySlots(nine).length, 2)
  assert.equal(nine.nodes.filter((node) => node.player).length, 9)

  const eight = pendingWithout([10, 3, 6])
  assert.equal(eight.startersStatus, 'PENDING_FPL')
  assert.equal(eight.nodes.length, 0)

  const noFormation = pendingWithout([10], { withFormation: false })
  assert.equal(noFormation.startersStatus, 'PENDING_FPL')
  assert.equal(noFormation.nodes.length, 0)
})

test('PARTIAL: invalid metadata (unknown id, duplicate, unused substitute) keeps waiting for FPL', () => {
  const data = sample('4-2-3-1', 'CLUB_DEFAULT')
  const players = data.players.slice(0, 10)
  const meta = data.evidence.players.slice(0, 10).map((player) => ({ ...player, matchPosition: null, rowIndex: null, slotIndex: null }))
  const lineup = (players, metadata) => matchLineup(players, { formation: '4-2-3-1', formationSource: 'CLUB_USUAL',
    startersStatus: 'PENDING_FPL', players: metadata }, 'home')
  assert.equal(lineup(players, meta).startersStatus, 'PARTIAL')
  assert.equal(lineup(players.slice(1), meta).startersStatus, 'PENDING_FPL', 'metadata id without a player')
  assert.equal(lineup(players, [...meta, meta[3]]).startersStatus, 'PENDING_FPL', 'duplicated id')
  assert.equal(lineup(players, meta.map((m, i) => i === 9 ? { ...m, role: 'SUB_UNUSED' } : m)).startersStatus, 'PENDING_FPL')
})

test('PARTIAL: one team with 11 and one with 10 are both drawn; 11 and 8 keep the page waiting', () => {
  const data = sample('4-2-3-1', 'CLUB_DEFAULT', 100)
  const full = matchLineup(data.players.slice(0, 12), { formation: '4-2-3-1', formationSource: 'CLUB_USUAL',
    startersStatus: 'PROVISIONAL', players: data.evidence.players.slice(0, 12) }, 'home')
  const ten = pendingWithout([10])
  const eight = pendingWithout([10, 3, 6])
  const waiting = (sides) => sides.some((team) => team.startersStatus === 'PENDING_FPL') // MatchDetail rule
  assert.equal(full.nodes.length, 11)
  assert.equal(waiting([full, ten]), false)
  assert.ok([full, ten].every((team) => team.nodes.length === 11))
  assert.equal(waiting([full, eight]), true)
})

test('PARTIAL: the arrangement does not depend on the order of the input players', () => {
  const layout = (team) => team.nodes.map((node) => `${node.layoutPosition}:${node.player?.playerId ?? '?'}`).join(' ')
  for (const dropped of [[10], [0], [10, 3], [7]]) {
    assert.equal(layout(pendingWithout(dropped, { reverse: true })), layout(pendingWithout(dropped)), String(dropped))
  }
})

test('11 starters: the illustration is the same as before the PARTIAL change', () => {
  const data = sample('4-2-3-1', 'CLUB_DEFAULT')
  const team = matchLineup(data.players.slice(0, 12), { formation: '4-2-3-1', formationSource: 'CLUB_USUAL',
    startersStatus: 'PROVISIONAL', players: data.evidence.players.slice(0, 12).map((player) => ({ ...player, matchPosition: null })) }, 'home')
  // Recorded from the code before this change (commit 4638415).
  assert.equal(team.nodes.map((node) => `${node.layoutPosition}:${node.player.playerId}`).join(' '),
    'GK:1 LB:2 CB:3 CB:4 RB:5 CM:6 CM:7 LW:8 CAM:9 RW:10 ST:11')
  const reversed = matchLineup([...data.players.slice(0, 12)].reverse(), { formation: '4-2-3-1', formationSource: 'CLUB_USUAL',
    startersStatus: 'PROVISIONAL', players: [...data.evidence.players.slice(0, 12)].reverse().map((player) => ({ ...player, matchPosition: null })) }, 'home')
  assert.deepEqual(reversed.nodes.map((node) => node.player.playerId), team.nodes.map((node) => node.player.playerId))
})

test('the "about 5 minutes after kickoff" hint disappears once the match is past 10 minutes', () => {
  const kickoff = '2026-12-30T20:00:00Z'
  assert.equal(showLineupWaitHint(kickoff, Date.parse('2026-12-30T20:06:00Z')), true)
  assert.equal(showLineupWaitHint(kickoff, Date.parse('2026-12-30T20:10:00Z')), true)
  assert.equal(showLineupWaitHint(kickoff, Date.parse('2026-12-30T20:10:01Z')), false)
  assert.equal(showLineupWaitHint(null, Date.parse('2026-12-30T21:00:00Z')), true, 'unknown kickoff: keep the hint')
})
