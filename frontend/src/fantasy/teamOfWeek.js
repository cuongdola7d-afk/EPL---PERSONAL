export const TEAM_OF_WEEK_SLOTS = ['GK', 'LB', 'LCB', 'RCB', 'RB', 'LCM', 'CM', 'RCM', 'LW', 'ST', 'RW']

// Premier League: a complete round schedules 20 clubs in ten distinct fixtures.
// Only schedule status matters; contest configuration and rating coverage do not.
export function completedTeamOfWeekGameweeks(matches) {
  const rounds = new Map()
  for (const match of matches) {
    if (!Number.isInteger(match.matchweek) || match.matchweek < 1 || match.matchweek > 38) continue
    const round = rounds.get(match.matchweek) ?? []
    round.push(match)
    rounds.set(match.matchweek, round)
  }
  return [...rounds].filter(([, fixtures]) => fixtures.length === 10 &&
    new Set(fixtures.map(match => match.id)).size === 10 &&
    new Set(fixtures.flatMap(match => [match.homeClubId, match.awayClubId])).size === 20 &&
    fixtures.every(match => match.status === 'FINISHED')).map(([week]) => week).sort((a, b) => a - b)
}

export function teamOfWeekGameweek(completedGameweeks, selection) {
  const selected = typeof selection === 'object' && selection !== null ? selection.gameweek : selection
  return completedGameweeks.includes(selected) ? selected : Math.max(...completedGameweeks, 0) || null
}

const permission = slot => ({ LCB: 'CB', RCB: 'CB', LCM: 'CM', RCM: 'CM' })[slot] ?? slot

function isValidMatchInfo(match) {
  if (match === undefined || match === null) return true
  if (typeof match !== 'object') return false
  if (!Number.isInteger(match.fixtureId) || typeof match.home !== 'boolean' || typeof match.opponent !== 'string') return false
  const intFields = ['goalsFor', 'goalsAgainst', 'minutes', 'goals', 'assists', 'yellowCards', 'redCards', 'saves', 'tackles', 'recoveries']
  if (!intFields.every(key => match[key] === null || match[key] === undefined || Number.isInteger(match[key]))) return false
  const numFields = ['xg', 'xa']
  return numFields.every(key => match[key] === null || match[key] === undefined || Number.isFinite(Number(match[key])))
}

export function isValidTeamOfWeek(team, gameweek) {
  if (!team || team.season !== 2026 || team.gameweek !== gameweek || team.formation !== '4-3-3' ||
      !['COMPLETE', 'INSUFFICIENT_DATA', 'MULTIPLE_MATCHES'].includes(team.status) ||
      !Array.isArray(team.picks) || team.picks.length !== 11 || !Array.isArray(team.missingSlots) ||
      !Array.isArray(team.conflicts) || !['playedCount', 'ratedCount', 'candidateCount', 'excludedMissingPositions',
        'excludedNullRatings', 'completedFixtures', 'recordedFixtures'].every(key => Number.isInteger(team[key]) && team[key] >= 0)) return false
  const seen = new Set()
  const missing = []
  for (let index = 0; index < 11; index++) {
    const pick = team.picks[index]
    if (!pick || pick.slot !== TEAM_OF_WEEK_SLOTS[index]) return false
    const player = pick.player
    if (player === null) { missing.push(pick.slot); continue }
    if (!player || !Number.isInteger(player.playerId) || player.playerId <= 0 || seen.has(player.playerId) ||
        typeof player.name !== 'string' || typeof player.club !== 'string' || !Number.isInteger(player.clubId) ||
        !Number.isInteger(player.fixtureId) || !Number.isFinite(player.rating) || !Array.isArray(player.eligiblePositions) ||
        !player.eligiblePositions.includes(permission(pick.slot)) || !isValidMatchInfo(player.match)) return false
    seen.add(player.playerId)
  }
  if (missing.join(',') !== team.missingSlots.join(',')) return false
  if (team.status === 'COMPLETE') {
    return missing.length === 0 && team.conflicts.length === 0 && Number.isFinite(team.totalRating) &&
      Math.round(team.totalRating * 100) === team.picks.reduce((sum, pick) => sum + Math.round(pick.player.rating * 100), 0)
  }
  return missing.length > 0 && team.totalRating === null && (team.status !== 'MULTIPLE_MATCHES' ||
    seen.size === 0 && team.conflicts.length > 0 && team.conflicts.every(conflict =>
      Number.isInteger(conflict.playerId) && typeof conflict.name === 'string' &&
      Array.isArray(conflict.fixtureIds) && conflict.fixtureIds.length > 1 && conflict.fixtureIds.every(Number.isInteger)))
}

export function towRatingTone(rating, mode = 'best') {
  if (!Number.isFinite(rating)) return 'na'
  if (mode === 'worst') return rating < 6 ? 'bad-low' : 'bad-mid'
  return rating >= 10 ? 'best-10' : rating >= 8 ? 'best-8' : rating >= 7 ? 'best-7' : rating >= 6 ? 'bad-mid' : 'bad-low'
}

function fmtInt(value, suffix = '') {
  return value === null || value === undefined ? '–' : `${value}${suffix}`
}

function fmtDecimal(value) {
  if (value === null || value === undefined) return '–'
  const num = Number(value)
  return Number.isFinite(num) ? num.toFixed(2) : '–'
}

export function buildTooltipModel(slot, player, gameweek, mode = 'best') {
  const match = player?.match ?? null
  const hasScore = match != null && match.goalsFor != null && match.goalsAgainst != null
  const result = !hasScore ? null : match.goalsFor > match.goalsAgainst ? 'W' : match.goalsFor < match.goalsAgainst ? 'L' : 'D'
  const score = hasScore ? `${match.goalsFor}–${match.goalsAgainst}` : '–'
  const opponentLine = match?.opponent ? `${match.home ? 'vs' : '@'} ${match.opponent}` : '–'
  const yellowCards = match?.yellowCards ?? 0
  const redCards = match?.redCards ?? 0
  const cards = {
    yellow: match?.yellowCards == null ? 0 : yellowCards,
    red: match?.redCards == null ? 0 : redCards,
    missing: match == null || (match.yellowCards == null && match.redCards == null),
  }
  const isGk = slot === 'GK'
  const mainStats = isGk
    ? [
        { label: 'Phút', value: fmtInt(match?.minutes, "'") },
        { label: 'Cứu thua', value: fmtInt(match?.saves) },
        { label: 'Thủng lưới', value: fmtInt(match?.goalsAgainst) },
        { label: 'Thẻ', cards },
      ]
    : [
        { label: 'Phút', value: fmtInt(match?.minutes, "'") },
        { label: 'Bàn', value: fmtInt(match?.goals) },
        { label: 'Kiến tạo', value: fmtInt(match?.assists) },
        { label: 'Thẻ', cards },
      ]
  const subStats = [
    { label: 'xG', value: fmtDecimal(match?.xg) },
    { label: 'xA', value: fmtDecimal(match?.xa) },
    { label: 'Tắc bóng', value: fmtInt(match?.tackles) },
    { label: 'Thu hồi', value: fmtInt(match?.recoveries) },
  ]
  return {
    slot,
    name: player.name,
    club: player.club,
    clubId: player.clubId,
    ratingText: player.rating.toFixed(1),
    ratingTone: towRatingTone(player.rating, mode),
    gameweekLabel: `GW${gameweek}`,
    result,
    score,
    opponentLine,
    mainStats,
    subStats,
  }
}
