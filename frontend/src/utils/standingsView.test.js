import test from 'node:test'
import assert from 'node:assert/strict'
import { recentClubForm, playerLeaders, ratingMinimum, ratingCandidates } from './standingsView.js'

const fixture = (id, date, homeGoals, awayGoals, extra = {}) => ({
  id, date, homeClubId: 1, awayClubId: 2, status: 'FINISHED', homeGoals, awayGoals, ...extra,
})

test('form keeps the latest five scored finished matches in oldest-to-newest order for either side', () => {
  const matches = [fixture(6, '2026-09-06', 0, 2), fixture(1, '2026-09-01', 5, 0),
    fixture(5, '2026-09-05', 1, 1), fixture(2, '2026-09-02', 0, 0),
    fixture(4, '2026-09-04', 2, 1), fixture(3, '2026-09-03', 0, 1),
    fixture(7, '2026-09-07', null, null), fixture(8, '2026-09-08', 2, 0, { status: 'LIVE' }),
    fixture(9, '2026-09-09', 1, 0, { homeClubId: 3, awayClubId: 4 })]
  assert.deepEqual(recentClubForm(matches, 1).map(row => row.match.id), [2, 3, 4, 5, 6])
  assert.deepEqual(recentClubForm(matches, 1).map(row => row.result), ['D', 'L', 'W', 'D', 'L'])
  assert.deepEqual(recentClubForm(matches, 2).map(row => row.result), ['D', 'W', 'L', 'D', 'W'])
  assert.equal(matches[0].id, 6)
})

test('leaderboards exclude missing values, retain confirmed zeroes and use stable tie ordering', () => {
  const players = [{ id: 1, name: 'C', goals: null }, { id: 2, name: 'B', goals: 3 },
    { id: 3, name: 'A', goals: 3 }, { id: 4, name: 'D', goals: 0 },
    { id: 5, name: 'E', goals: undefined }]
  assert.deepEqual(playerLeaders(players, 'goals').map(row => row.id), [3, 2, 4])
  assert.deepEqual(playerLeaders(players, 'goals', 1).map(row => row.id), [3])
  assert.equal(players[0].id, 1)
})

const rated = (id, name, averageRating, ratedAppearances) => ({ id, name, averageRating, ratedAppearances })

test('rating minimum is half of the highest rated-match count, rounded up', () => {
  assert.equal(ratingMinimum([rated(1, 'A', 7, 16), rated(2, 'B', 7, 3), rated(3, 'C', null, 0)]), 8)
  assert.equal(ratingMinimum([rated(1, 'A', 7, 15)]), 8)
  assert.equal(ratingMinimum([rated(1, 'A', 7, 1)]), 1)
  assert.equal(ratingMinimum([rated(1, 'A', null, 0)]), 0)
})

test('rating leaderboard keeps the top seven players who reach the minimum', () => {
  const players = [rated(1, 'Few matches', 9.5, 5), rated(2, 'Unrated', null, 0),
    rated(3, 'H', 7.0, 8), rated(4, 'G', 7.1, 9), rated(5, 'F', 7.2, 16), rated(6, 'E', 7.3, 12),
    rated(7, 'D', 7.4, 10), rated(8, 'C', 7.5, 11), rated(9, 'B', 7.6, 14), rated(10, 'A', 7.6, 13),
    rated(11, 'Seven', 6.9, 7)]
  const minimum = ratingMinimum(players)
  assert.equal(minimum, 8)
  const leaders = playerLeaders(ratingCandidates(players, minimum), 'averageRating')
  assert.deepEqual(leaders.map(row => row.id), [10, 9, 8, 7, 6, 5, 4])
  assert.equal(leaders.length, 7)
  assert.ok(!leaders.some(row => row.id === 1 || row.id === 11))
})

test('rating leaderboard is empty when the API does not send the rating fields yet', () => {
  const players = [{ id: 1, name: 'A', goals: 3 }, { id: 2, name: 'B', goals: 1 }]
  assert.equal(ratingMinimum(players), null)
  assert.deepEqual(ratingCandidates(players), [])
  assert.deepEqual(playerLeaders(players, 'goals').map(row => row.id), [1, 2])
})
