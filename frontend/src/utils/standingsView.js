import { clubMatchResult } from './clubView.js'

export function recentClubForm(matches, clubId) {
  return matches.filter(match => (match.homeClubId === clubId || match.awayClubId === clubId) &&
    clubMatchResult(match, clubId) !== null)
    .sort((a, b) => b.date.localeCompare(a.date) || b.id - a.id)
    .slice(0, 5).reverse().map(match => ({ match, result: clubMatchResult(match, clubId) }))
}

export function playerLeaders(players, metric, limit = 7) {
  return players.filter(player => Number.isFinite(player[metric]) &&
    (metric !== 'averageRating' || player.ratedAppearances > 0))
    .sort((a, b) => b[metric] - a[metric] || a.name.localeCompare(b.name, 'vi') || a.id - b.id)
    .slice(0, limit)
}

// Minimum rated matches for the rating leaderboard: half of the most rated player's count, rounded up.
// Returns null when the API does not send ratedAppearances yet (older backend).
export function ratingMinimum(players) {
  const counts = players.map(player => player.ratedAppearances).filter(Number.isInteger)
  if (!counts.length) return null
  return Math.ceil(Math.max(...counts) / 2)
}

export function ratingCandidates(players, minimum = ratingMinimum(players)) {
  if (minimum === null) return []
  return players.filter(player => player.ratedAppearances >= minimum)
}
