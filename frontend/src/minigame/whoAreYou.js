// "Bạn là cầu thủ nào": 8 câu hỏi vui, ghép người chơi với một cầu thủ Premier League 2026/27.
// Toàn bộ logic chạy ở trình duyệt, chỉ dùng danh sách cầu thủ công khai /api/players.

export const WHO_SEASON = 2026
export const WHO_HASH = '#minigame/who'
export const WHO_SHARE_URL = 'https://prismaxi.vercel.app/#minigame/who'

// Mỗi lựa chọn cộng điểm cho vài "nét" (trait). Vị trí đá ở câu 1 nặng nhất.
export const QUESTIONS = [
  {
    id: 'spot',
    title: 'Đá phủi Chủ nhật, bạn tự giác đứng đâu?',
    options: [
      { label: 'Cắm trên, bóng tới chân là sút', traits: { FWD: 4, goal: 2 } },
      { label: 'Giữa sân, cầm bóng chia bài cho cả đội', traits: { MID: 4, create: 2 } },
      { label: 'Đứng sau, ai qua được thì mời về', traits: { DEF: 4, defend: 2 } },
      { label: 'Khung thành, vì nói thật là lười chạy', traits: { GK: 5 } },
    ],
  },
  {
    id: 'mistake',
    title: 'Đồng đội chuyền hỏng ngay trước mặt, bạn làm gì?',
    options: [
      { label: 'Lao vào đòi lại bóng, không nói một lời', traits: { defend: 2, MID: 1 } },
      { label: 'Vỗ tay: "không sao, quả sau"', traits: { create: 2, prime: 1 } },
      { label: 'Dang hai tay lên trời, sao không đưa tôi', traits: { goal: 2, star: 1 } },
      { label: 'Hô cả hàng thủ dâng lên, giữ cự ly', traits: { DEF: 1, GK: 1, vet: 1 } },
    ],
  },
  {
    id: 'groupchat',
    title: 'Trong group chat của đội, bạn là kiểu…',
    options: [
      { label: 'Người chốt kèo, chốt sân, chốt luôn đội hình', traits: { create: 1, vet: 2 } },
      { label: 'Người gửi clip bàn thắng của chính mình', traits: { goal: 2, star: 1 } },
      { label: 'Seen không rep, nhưng tối nào cũng có mặt', traits: { defend: 2 } },
      { label: 'Thánh meme, đội thua là có ảnh chế', traits: { young: 2, wide: 1 } },
    ],
  },
  {
    id: 'style',
    title: 'Phong cách đá của bạn, gói gọn một câu?',
    options: [
      { label: 'Ít nói, làm nhiều, không cần lên highlight', traits: { defend: 2, DEF: 1 } },
      { label: 'Một pha đi bóng bằng cả thanh xuân', traits: { wide: 3, young: 1 } },
      { label: 'Đơn giản là hiệu quả, chạm ít ghi nhiều', traits: { goal: 2, FWD: 1 } },
      { label: 'Thà kiến tạo còn hơn ghi bàn', traits: { create: 3 } },
    ],
  },
  {
    id: 'foot',
    title: 'Chân thuận của bạn?',
    options: [
      { label: 'Chân phải, như số đông', foot: 'RIGHT' },
      { label: 'Chân trái, hiếm và quý', foot: 'LEFT' },
      { label: 'Hai chân như nhau', foot: 'BOTH' },
      { label: 'Chân nào cũng tạm, tuỳ hôm', foot: null },
    ],
  },
  {
    id: 'height',
    title: 'Vóc dáng của bạn trên sân?',
    options: [
      { label: 'Cao to, bóng bổng là của tôi', height: 'tall' },
      { label: 'Vừa vặn, không cao không thấp', height: 'mid' },
      { label: 'Nhỏ con nhưng lắt léo khó bắt', height: 'small' },
    ],
  },
  {
    id: 'career',
    title: 'Sự nghiệp của bạn đang ở đoạn nào?',
    options: [
      { label: 'Mới vào nghề, đang lên như diều gặp gió', traits: { young: 3 } },
      { label: 'Đang độ chín, phong độ đỉnh nóc kịch trần', traits: { prime: 3 } },
      { label: 'Lão làng, kinh nghiệm dày hơn hồ sơ', traits: { vet: 3 } },
    ],
  },
  {
    id: 'legacy',
    title: 'Bạn muốn được nhớ đến như…',
    options: [
      { label: 'Ngôi sao trên poster, tên in sau lưng áo fan', traits: { star: 3 } },
      { label: 'Người hùng thầm lặng, ai cũng cần', traits: { defend: 2, humble: 2 } },
      { label: 'Viên ngọc thô chờ ngày toả sáng', traits: { young: 2, humble: 2 } },
      { label: 'Người giữ nhịp cho cả đội', traits: { create: 2, MID: 1 } },
    ],
  },
]

const GROUP_OF_POSITION = { GOALKEEPER: 'GK', DEFENDER: 'DEF', MIDFIELDER: 'MID', FORWARD: 'FWD' }
const WIDE_POSITIONS = new Set(['LW', 'RW', 'LM', 'RM'])
const FULLBACK_POSITIONS = new Set(['LB', 'RB'])
const MIN_OVR = 70

// Cầu thủ chạy cánh được tính cho cả tuyến giữa lẫn tuyến trên.
function fitsGroup(player, group) {
  if (GROUP_OF_POSITION[player.position] === group) return true
  return WIDE_POSITIONS.has(player.primaryPosition ?? '') && (group === 'FWD' || group === 'MID')
}

export const ARCHETYPES = {
  KEEPER: {
    title: 'Người gác đền',
    line: 'Cả đội có thể yên tâm ăn mừng sớm, vì phía sau đã có bạn. Áp lực với bạn chỉ như gió mùa, thổi qua rồi thôi.',
  },
  WALL: {
    title: 'Bức tường thép',
    line: 'Tiền đạo đối phương gặp bạn là phải xem lại lựa chọn cuộc đời. Không cần lên highlight, miễn đối thủ không lên được bảng tỉ số.',
  },
  FULLBACK: {
    title: 'Hậu vệ chạy không biết mệt',
    line: 'Lên công về thủ như shipper giờ cao điểm. Cả hành lang cánh là nhà của bạn, khách tới phải gõ cửa.',
  },
  ANCHOR: {
    title: 'Máy quét giữa sân',
    line: 'Bạn là người ai cũng cần mà ít ai khen. Đội thắng thì bạn bị quên, đội thua thì cả sân hỏi: ủa nó đâu rồi?',
  },
  MAESTRO: {
    title: 'Nhạc trưởng',
    line: 'Bạn không cần ghi bàn, bạn chỉ cần đồng đội biết chạy chỗ. Kiến tạo xong vẫn chỉ tay về người ghi bàn như chưa có gì xảy ra.',
  },
  WINGER: {
    title: 'Cánh én tốc độ',
    line: 'Một pha đi bóng bằng cả thanh xuân: hôm thì thành siêu phẩm, hôm thì thành ảnh chế. Nhưng không ai dám để bạn một mình.',
  },
  STRIKER: {
    title: 'Sát thủ vòng cấm',
    line: 'Chạm bóng năm lần, ghi một bàn, phần còn lại của trận là đứng chờ. Hiệu suất là chân ái, xà ngang là bạn thân.',
  },
}

const TAG_LABELS = {
  young: 'Đang lên',
  vet: 'Lão làng',
  star: 'Ngôi sao',
  humble: 'Thầm lặng',
  tall: 'Không chiến',
  small: 'Nhỏ mà có võ',
}

export function isAnswerList(answers) {
  return Array.isArray(answers) &&
    answers.length === QUESTIONS.length &&
    answers.every((answer, index) => Number.isInteger(answer) && answer >= 0 && answer < QUESTIONS[index].options.length)
}

export function encodeAnswers(answers) {
  return isAnswerList(answers) ? answers.join('') : null
}

export function decodeAnswers(code) {
  if (typeof code !== 'string' || !/^\d+$/.test(code) || code.length !== QUESTIONS.length) return null
  const answers = [...code].map(Number)
  return isAnswerList(answers) ? answers : null
}

export function parseWhoRoute(hash) {
  if (hash === WHO_HASH) return { game: 'WHO', code: null }
  const match = /^#minigame\/who\/r\/(\d+)$/.exec(hash ?? '')
  if (!match) return null
  return { game: 'WHO', code: decodeAnswers(match[1]) ? match[1] : null }
}

export const whoResultHash = answers => `${WHO_HASH}/r/${encodeAnswers(answers)}`

export function buildProfile(answers) {
  const traits = {}
  let foot = null
  let height = null
  answers.forEach((answer, index) => {
    const option = QUESTIONS[index].options[answer]
    Object.entries(option.traits ?? {}).forEach(([key, value]) => { traits[key] = (traits[key] ?? 0) + value })
    if (option.foot !== undefined) foot = option.foot
    if (option.height !== undefined) height = option.height
  })
  const groups = ['GK', 'DEF', 'MID', 'FWD']
  const group = groups.reduce((best, key) => ((traits[key] ?? 0) > (traits[best] ?? 0) ? key : best), groups[answers[0]] ?? 'MID')
  return { traits, foot, height, group }
}

function ageOn(birthDate, now) {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(birthDate ?? '')
  if (!match) return null
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])]
  let age = now.getUTCFullYear() - year
  if (now.getUTCMonth() + 1 < month || (now.getUTCMonth() + 1 === month && now.getUTCDate() < day)) age -= 1
  return age
}

export function eligibleWhoPlayers(players) {
  return (Array.isArray(players) ? players : []).filter(player =>
    player && typeof player.name === 'string' && player.name.trim() &&
    GROUP_OF_POSITION[player.position] &&
    Number.isInteger(player.fc27Overall) && player.fc27Overall >= MIN_OVR &&
    typeof player.club === 'string' && player.club.trim())
}

export function archetypeFor(player, profile) {
  const group = GROUP_OF_POSITION[player.position]
  const primary = player.primaryPosition ?? ''
  if (group === 'GK') return 'KEEPER'
  if (group === 'DEF') return FULLBACK_POSITIONS.has(primary) ? 'FULLBACK' : 'WALL'
  if (WIDE_POSITIONS.has(primary)) return 'WINGER'
  if (group === 'FWD' || primary === 'ST') return 'STRIKER'
  if (primary === 'CAM') return 'MAESTRO'
  const t = profile?.traits ?? {}
  return (t.defend ?? 0) > (t.create ?? 0) ? 'ANCHOR' : 'MAESTRO'
}

function roleFit(player, profile) {
  const t = profile.traits
  const primary = player.primaryPosition ?? ''
  const wide = WIDE_POSITIONS.has(primary)
  switch (profile.group) {
    case 'DEF':
      if (FULLBACK_POSITIONS.has(primary)) return (t.create ?? 0) + (t.wide ?? 0) * 1.5
      return (t.defend ?? 0) + (profile.height === 'tall' ? 2 : 0)
    case 'MID':
      if (primary === 'CAM') return (t.create ?? 0) * 1.2 + (t.goal ?? 0) * 0.5
      if (wide) return (t.wide ?? 0) * 1.5 + (t.goal ?? 0) * 0.5
      return (t.defend ?? 0) + (t.create ?? 0) * 0.8
    case 'FWD':
      if (wide) return (t.wide ?? 0) * 1.5 + (t.create ?? 0) * 0.7
      return (t.goal ?? 0) * 1.2
    default:
      return 0
  }
}

function heightBand(cm) {
  if (!Number.isFinite(cm)) return null
  if (cm >= 187) return 'tall'
  if (cm <= 177) return 'small'
  return 'mid'
}

function ageBand(age) {
  if (age === null) return null
  if (age <= 22) return 'young'
  if (age >= 31) return 'vet'
  return 'prime'
}

// Điểm khớp của một cầu thủ với hồ sơ người chơi. Càng cao càng giống.
export function scorePlayer(player, profile, stats, now = new Date()) {
  const t = profile.traits
  const group = GROUP_OF_POSITION[player.position]
  let score = (t[group] ?? 0) * 6
  if (fitsGroup(player, profile.group)) score += 12
  score += roleFit(player, profile) * 2

  const goals = Number.isFinite(player.goals) ? player.goals : 0
  const assists = Number.isFinite(player.assists) ? player.assists : 0
  score += (t.goal ?? 0) * (goals / Math.max(1, stats.maxGoals)) * 4
  score += (t.create ?? 0) * (assists / Math.max(1, stats.maxAssists)) * 4

  const ovrShare = (player.fc27Overall - MIN_OVR) / Math.max(1, stats.maxOvr - MIN_OVR)
  score += (t.star ?? 0) * ovrShare * 4
  score += (t.humble ?? 0) * (1 - ovrShare) * 3

  const band = ageBand(ageOn(player.birthDate, now))
  if (band && t[band]) score += t[band] * 2

  if (profile.foot && player.preferredFoot === profile.foot) score += profile.foot === 'RIGHT' ? 2 : 6
  const hBand = heightBand(player.heightCm)
  if (profile.height && hBand === profile.height) score += 4
  return score
}

function hashString(text) {
  let hash = 2166136261
  for (const char of text) {
    hash ^= char.codePointAt(0)
    hash = Math.imul(hash, 16777619)
  }
  return hash >>> 0
}

export function rankPlayers(players, answers, now = new Date()) {
  const pool = eligibleWhoPlayers(players)
  if (!pool.length || !isAnswerList(answers)) return []
  const profile = buildProfile(answers)
  const stats = {
    maxGoals: Math.max(...pool.map(p => (Number.isFinite(p.goals) ? p.goals : 0))),
    maxAssists: Math.max(...pool.map(p => (Number.isFinite(p.assists) ? p.assists : 0))),
    maxOvr: Math.max(...pool.map(p => p.fc27Overall)),
  }
  return pool
    .map(player => ({ player, score: scorePlayer(player, profile, stats, now) }))
    .sort((a, b) => b.score - a.score || b.player.fc27Overall - a.player.fc27Overall || a.player.id - b.player.id)
}

function matchReasons(player, profile, now) {
  const reasons = []
  const age = ageOn(player.birthDate, now)
  if (profile.foot && profile.foot !== 'RIGHT' && player.preferredFoot === profile.foot) {
    reasons.push(profile.foot === 'LEFT' ? 'Cùng thuận chân trái' : 'Cũng đá được cả hai chân')
  }
  const hBand = heightBand(player.heightCm)
  if (profile.height && hBand === profile.height && Number.isFinite(player.heightCm)) {
    reasons.push(profile.height === 'tall' ? `Cao ${player.heightCm} cm, bóng bổng là của mình` :
      profile.height === 'small' ? `Chỉ ${player.heightCm} cm mà lắt léo` : `Cao ${player.heightCm} cm, vừa vặn như bạn`)
  }
  const band = ageBand(age)
  if (band && profile.traits[band]) {
    reasons.push(band === 'young' ? `Mới ${age} tuổi, đang lên` : band === 'vet' ? `${age} tuổi, lão làng thứ thiệt` : `${age} tuổi, đúng độ chín`)
  }
  if ((profile.traits.goal ?? 0) >= 3 && player.goals > 0) reasons.push(`Đã ghi ${player.goals} bàn mùa này`)
  if ((profile.traits.create ?? 0) >= 3 && player.assists > 0) reasons.push(`Đã có ${player.assists} kiến tạo mùa này`)
  if ((profile.traits.star ?? 0) >= 3 && player.fc27Overall >= 83) reasons.push(`OVR ${player.fc27Overall}, đúng chất ngôi sao`)
  return reasons.slice(0, 3)
}

function tagsFor(player, profile, now) {
  const tags = []
  const t = profile.traits
  const band = ageBand(ageOn(player.birthDate, now))
  if ((t.young ?? 0) >= 3 && band === 'young') tags.push(TAG_LABELS.young)
  else if ((t.vet ?? 0) >= 3 && band === 'vet') tags.push(TAG_LABELS.vet)
  if ((t.star ?? 0) >= 3 && player.fc27Overall >= 83) tags.push(TAG_LABELS.star)
  else if ((t.humble ?? 0) >= 2 && player.fc27Overall < 83) tags.push(TAG_LABELS.humble)
  if (heightBand(player.heightCm) === 'tall' && profile.height === 'tall') tags.push(TAG_LABELS.tall)
  if (heightBand(player.heightCm) === 'small' && profile.height === 'small') tags.push(TAG_LABELS.small)
  return tags.slice(0, 3)
}

const POSITION_LABELS = {
  GK: 'Thủ môn', CB: 'Trung vệ', LB: 'Hậu vệ trái', RB: 'Hậu vệ phải', LWB: 'Hậu vệ cánh trái', RWB: 'Hậu vệ cánh phải',
  CDM: 'Tiền vệ phòng ngự', DM: 'Tiền vệ phòng ngự', CM: 'Tiền vệ trung tâm', CAM: 'Tiền vệ tấn công', AM: 'Tiền vệ tấn công',
  LM: 'Tiền vệ cánh trái', RM: 'Tiền vệ cánh phải', LW: 'Tiền đạo cánh trái', RW: 'Tiền đạo cánh phải',
  ST: 'Tiền đạo cắm', CF: 'Tiền đạo',
}
const GROUP_LABELS = { GK: 'Thủ môn', DEF: 'Hậu vệ', MID: 'Tiền vệ', FWD: 'Tiền đạo' }
const FOOT_LABELS = { RIGHT: 'Thuận chân phải', LEFT: 'Thuận chân trái', BOTH: 'Thuận hai chân' }

// Vị trí bằng tiếng Việt, ví dụ "Tiền đạo cắm".
export function positionLabel(player) {
  return POSITION_LABELS[player?.primaryPosition ?? ''] ?? GROUP_LABELS[GROUP_OF_POSITION[player?.position]] ?? ''
}

// Hồ sơ của chính cầu thủ (không phải điểm giống người chơi), nên tách khỏi "Giống bạn ở chỗ".
export function playerFacts(player) {
  const facts = []
  if (FOOT_LABELS[player.preferredFoot]) facts.push(FOOT_LABELS[player.preferredFoot])
  if (Number.isFinite(player.heightCm)) facts.push(`Cao ${player.heightCm} cm`)
  if (player.shirtNumber != null && player.shirtNumber !== '') facts.push(`Áo số ${player.shirtNumber}`)
  return facts
}

// Kết quả cố định cho cùng một bộ câu trả lời (để link chia sẻ ra cùng người),
// nhưng không phải lúc nào cũng là người đứng đầu: chọn trong 3 người khớp nhất.
export function pickResult(players, answers, now = new Date()) {
  const ranked = rankPlayers(players, answers, now)
  if (!ranked.length) return null
  const profile = buildProfile(answers)
  // Giữ đúng tuyến người chơi đã chọn (chọn khung thành thì phải ra thủ môn).
  const sameGroup = ranked.filter(item => fitsGroup(item.player, profile.group))
  const candidates = sameGroup.length ? sameGroup : ranked
  // Chỉ bốc thăm giữa những người khớp gần ngang nhau, để kết quả luôn hợp lý.
  const margin = Math.max(6, Math.abs(candidates[0].score) * 0.1)
  const top = candidates.slice(0, 3).filter(item => item.score >= candidates[0].score - margin)
  const choice = top[hashString(encodeAnswers(answers)) % top.length]
  const player = choice.player
  const archetypeKey = archetypeFor(player, profile)
  return {
    player,
    archetypeKey,
    archetype: ARCHETYPES[archetypeKey],
    reasons: matchReasons(player, profile, now),
    tags: tagsFor(player, profile, now),
    facts: playerFacts(player),
    runnersUp: top.filter(item => item !== choice).map(item => item.player),
  }
}
