// Pure rules for the top of the match detail page (red cards under the scorers, pitch sub-out arrow).
import { matchPlayerValue } from './matchView.js'

function cleanName(name) {
  return typeof name === 'string' && name.trim() ? name.trim() : null
}

/**
 * Red cards for the hero, per side: [{ key, playerName, text }]. Live data (side, playerName, approxMinute) wins;
 * without live data, players with redCards > 0 are listed without a minute (it is never guessed from minutes
 * played). One entry per player. Returns null when there is no red card, so no empty space is left.
 */
export function buildHeroRedCards({ liveState = null, homePlayers = [], awayPlayers = [], evidenceStatus = null,
  formatName = (name) => name } = {}) {
  const sides = { home: [], away: [] }
  const seen = new Set()
  const add = (side, identity, playerName, minute) => {
    if (side !== 'home' && side !== 'away') return
    const name = cleanName(playerName)
    if (!name) return
    const key = `${side}:${identity ?? name}`
    if (seen.has(key)) return
    seen.add(key)
    const hasMinute = Number.isInteger(minute) && minute >= 0
    sides[side].push({ key, playerName: name, text: `${formatName(name)}${hasMinute ? ` ${minute}'` : ''}` })
  }

  if (liveState) {
    for (const card of Array.isArray(liveState.redCards) ? liveState.redCards : []) {
      if (!card || typeof card !== 'object') continue
      add(card.side, card.playerId ?? card.fplElementId, card.playerName, card.approxMinute)
    }
  } else {
    const fromPlayers = (players, side) => {
      for (const player of Array.isArray(players) ? players : []) {
        if ((matchPlayerValue(player, 'redCards', evidenceStatus) ?? 0) > 0) {
          add(side, player.playerId, player.playerName, null)
        }
      }
    }
    fromPlayers(homePlayers, 'home')
    fromPlayers(awayPlayers, 'away')
  }
  return sides.home.length > 0 || sides.away.length > 0 ? sides : null
}

/**
 * Provisional data has no substitution minute, so a starter who played fewer minutes than his team shows "↓N'".
 * A sent-off player also played fewer minutes but was not substituted: he keeps only his red card icon.
 */
export function isProvisionalSubOut({ isProvisional, player, minutes, teamMaxMinutes, evidenceStatus = null }) {
  return Boolean(isProvisional) &&
    player?.substitutionOutMinute == null &&
    minutes != null &&
    teamMaxMinutes != null &&
    teamMaxMinutes > 0 &&
    minutes < teamMaxMinutes &&
    (matchPlayerValue(player, 'redCards', evidenceStatus) ?? 0) === 0
}
