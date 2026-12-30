import { formationLines, matchLineup } from './matchLineup.js'
import { matchPlayerState } from './matchView.js'

const GROUPS = ['G', 'D', 'M', 'F']
const GROUP_OF = { GK: 'G', G: 'G', D: 'D', M: 'M', F: 'F' }

const POSITION_LABELS = {
  GK: 'Thủ môn', LB: 'Hậu vệ trái', LWB: 'Hậu vệ trái', RB: 'Hậu vệ phải', RWB: 'Hậu vệ phải',
  CB: 'Trung vệ', LCB: 'Trung vệ', RCB: 'Trung vệ',
  CM: 'Tiền vệ', LCM: 'Tiền vệ', RCM: 'Tiền vệ', DM: 'Tiền vệ', LDM: 'Tiền vệ', RDM: 'Tiền vệ', CDM: 'Tiền vệ',
  LM: 'Tiền vệ trái', RM: 'Tiền vệ phải',
  CAM: 'Tiền vệ công', AM: 'Tiền vệ công', LAM: 'Tiền vệ công', RAM: 'Tiền vệ công',
  LW: 'Chạy cánh trái', RW: 'Chạy cánh phải', ST: 'Tiền đạo', LST: 'Tiền đạo', RST: 'Tiền đạo', CF: 'Tiền đạo',
}
const GROUP_LABELS = { G: 'Thủ môn', D: 'Hậu vệ', M: 'Tiền vệ', F: 'Tiền đạo' }

function group(player) {
  return GROUP_OF[player.position] ?? GROUP_OF[player.seasonPosition] ?? 'M'
}

export function positionLabel(entry) {
  if (entry.bench) return 'Dự bị'
  return POSITION_LABELS[entry.slotLabel] ?? GROUP_LABELS[group(entry.player)]
}

/**
 * One club of one match for rating. Starters go on the pitch: with the match formation in their slots,
 * otherwise in columns by position group (never an invented slot). Substitutes who came on go below.
 * along: 0 own goal → 1 opposition goal; across: 0 team's left → 1 team's right. rows: number of lines.
 * labelUp: the name goes above the disc because a node in the next line sits at the same height
 * (on narrow pitches the two names would touch).
 */
export function fanSquad(players, lineup, ratableIds, minutesOf = player => player.minutes ?? null) {
  const ratable = new Set(ratableIds)
  const team = matchLineup(players, lineup, 'home')
  const lines = formationLines(team.formation)
  // A pitch with an unknown starter (empty slot) is not used for rating: the old column layout applies.
  const fullPitch = team.nodes.length === 11 && team.nodes.every(node => node.player)
  let starters = []
  let bench = []
  let rows = 4

  if (fullPitch && lines) {
    rows = lines.length
    starters = team.nodes.map(node => ({
      player: node.player,
      row: node.rowIndex,
      along: node.rowIndex / (lines.length - 1),
      across: (node.slotIndex + 0.5) / lines[node.rowIndex],
      slotLabel: node.layoutPosition,
    }))
  } else {
    const known = team.starters.length === 11
    const onPitch = known ? team.starters
      : players.filter(player => matchPlayerState(player) === 'played' || ratable.has(player.playerId))
    const present = GROUPS.filter(code => onPitch.some(player => group(player) === code))
    rows = Math.max(present.length, 2)
    starters = present.flatMap((code, column) => {
      const members = onPitch.filter(player => group(player) === code).sort((a, b) => a.playerId - b.playerId)
      return members.map((player, index) => ({
        player,
        row: column,
        along: present.length > 1 ? column / (present.length - 1) : 0.5,
        across: (index + 0.5) / members.length,
        slotLabel: null,
      }))
    })
    if (known) bench = team.substitutes
  }
  if (fullPitch) bench = team.substitutes
  // Bench: ratable first, then most minutes (unknown last), then id for a stable order.
  const benchEntries = bench.map(player => ({ player, bench: true, slotLabel: null, minutes: minutesOf(player) }))
    .sort((a, b) => Number(ratable.has(b.player.playerId)) - Number(ratable.has(a.player.playerId)) ||
      (b.minutes ?? -1) - (a.minutes ?? -1) || a.player.playerId - b.player.playerId)
  starters.sort((a, b) => a.along - b.along || a.across - b.across)
  for (const entry of starters) {
    entry.labelUp = entry.row % 2 === 1 && starters.some(other =>
      Math.abs(other.row - entry.row) === 1 && Math.abs(other.across - entry.across) < 0.12)
  }
  const order = [...starters, ...benchEntries].map(entry => entry.player.playerId).filter(id => ratable.has(id))
  return { starters, bench: benchEntries, rows, order, ratable }
}
