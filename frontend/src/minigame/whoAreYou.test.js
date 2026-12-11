import test from 'node:test'
import assert from 'node:assert/strict'
import {
  ARCHETYPES,
  QUESTIONS,
  archetypeFor,
  buildProfile,
  decodeAnswers,
  eligibleWhoPlayers,
  encodeAnswers,
  parseWhoRoute,
  playerFacts,
  positionLabel,
  pickResult,
  rankPlayers,
  whoResultHash,
} from './whoAreYou.js'

const p = (id, name, club, position, primaryPosition, goals, assists, fc27Overall, birthDate, heightCm, preferredFoot, shirtNumber) =>
  ({ id, name, club, position, primaryPosition, goals, assists, fc27Overall, birthDate, heightCm, preferredFoot, shirtNumber, nationality: 'England' })

// Trích từ /api/players?season=2026 ngày 11/12/2026.
const PLAYERS = [
  p(1, 'Alexander Isak', 'Liverpool FC', 'FORWARD', 'ST', 7, 1, 86, '1999-09-21', 193, 'RIGHT', 9),
  p(2, 'Bruno Fernandes', 'Manchester United FC', 'MIDFIELDER', 'CAM', 5, 4, 89, '1994-09-08', 179, 'RIGHT', 8),
  p(3, 'Bukayo Saka', 'Arsenal FC', 'MIDFIELDER', 'RW', 3, 0, 87, '2001-09-05', 178, 'LEFT', 7),
  p(4, 'Alisson Becker', 'Liverpool FC', 'GOALKEEPER', 'GK', 0, 0, 87, '1992-10-02', 193, 'RIGHT', 1),
  p(5, 'Abdukodir Khusanov', 'Manchester City FC', 'DEFENDER', 'CB', 0, 0, 82, '2004-02-29', 186, 'RIGHT', 45),
  p(6, 'Andy Robertson', 'Tottenham Hotspur FC', 'DEFENDER', 'LB', 0, 4, 80, '1994-03-11', 178, 'LEFT', 3),
  p(7, 'Alexis Mac Allister', 'Liverpool FC', 'MIDFIELDER', 'CM', 1, 1, 84, '1998-12-24', 176, 'RIGHT', 10),
  p(8, 'Cole Palmer', 'Chelsea FC', 'MIDFIELDER', 'CAM', 3, 4, 85, '2002-05-06', 185, 'LEFT', 10),
  p(9, 'Adam Wharton', 'Crystal Palace FC', 'MIDFIELDER', 'CM', 1, 1, 82, '2004-02-06', 182, 'LEFT', 20),
  p(10, 'Benjamin Sesko', 'Manchester United FC', 'FORWARD', 'ST', 1, 0, 82, '2003-05-31', 195, 'RIGHT', 30),
  p(11, 'Bradley Barcola', 'Liverpool FC', 'MIDFIELDER', 'LW', 1, 4, 85, '2002-09-02', 182, 'RIGHT', 29),
  p(12, 'Ben White', 'Arsenal FC', 'DEFENDER', 'RB', 0, 3, 81, '1997-10-08', 186, 'RIGHT', 4),
  p(13, 'Bryan Mbeumo', 'Manchester United FC', 'MIDFIELDER', 'RM', 4, 1, 84, '1999-08-07', 173, 'LEFT', 19),
  p(14, 'Bart Verbruggen', 'Brighton & Hove Albion FC', 'GOALKEEPER', 'GK', 0, 0, 81, '2002-08-18', 193, 'RIGHT', 1),
  p(15, 'Chris Wood', 'Nottingham Forest FC', 'FORWARD', 'ST', 0, 0, 81, '1991-12-07', 191, 'RIGHT', 9),
  p(16, 'Boubacar Kamara', 'Aston Villa FC', 'MIDFIELDER', 'CM', 0, 1, 84, '1999-11-23', 184, 'RIGHT', 8),
  p(17, 'Archie Gray', 'Tottenham Hotspur FC', 'MIDFIELDER', 'CM', 1, 0, 77, '2006-03-12', 187, 'RIGHT', 14),
  p(18, 'Charalampos Kostoulas', 'Brighton & Hove Albion FC', 'FORWARD', 'ST', 3, 2, 73, '2007-05-30', 185, 'RIGHT', 19),
  p(19, 'Amad Diallo', 'Manchester United FC', 'MIDFIELDER', 'RM', 0, 0, 79, '2002-07-11', 173, 'LEFT', 16),
  p(20, 'Calvin Bassey', 'Fulham FC', 'DEFENDER', 'CB', 0, 0, 78, '1999-12-31', 185, 'LEFT', 3),
  p(21, 'Cristhian Mosquera', 'Arsenal FC', 'DEFENDER', 'CB', 0, 0, 78, '2004-06-27', 191, 'RIGHT', 3),
  p(22, 'Alex Cairns', 'Leeds United FC', 'GOALKEEPER', 'GK', 0, 0, 62, '1993-01-04', 183, 'RIGHT', 21),
]
const NOW = new Date('2026-12-11T00:00:00Z')

test('mọi câu hỏi có tiêu đề và ít nhất 3 lựa chọn', () => {
  assert.equal(QUESTIONS.length, 8)
  for (const question of QUESTIONS) {
    assert.ok(question.title.length > 5)
    assert.ok(question.options.length >= 3 && question.options.length <= 4)
  }
})

test('mã câu trả lời đi và về giữ nguyên', () => {
  const answers = [0, 2, 1, 3, 1, 0, 2, 3]
  assert.equal(encodeAnswers(answers), '02131023')
  assert.deepEqual(decodeAnswers('02131023'), answers)
  assert.equal(decodeAnswers('0213102'), null)
  assert.equal(decodeAnswers('02131093'), null, 'câu 6 chỉ có 3 lựa chọn')
  assert.equal(decodeAnswers('abc'), null)
  assert.equal(encodeAnswers([0, 1]), null)
})

test('đọc đường dẫn quiz và kết quả', () => {
  assert.deepEqual(parseWhoRoute('#minigame/who'), { game: 'WHO', code: null })
  assert.deepEqual(parseWhoRoute('#minigame/who/r/00000000'), { game: 'WHO', code: '00000000' })
  assert.deepEqual(parseWhoRoute('#minigame/who/r/99999999'), { game: 'WHO', code: null })
  assert.equal(parseWhoRoute('#minigame/wordle'), null)
  assert.equal(whoResultHash([0, 0, 0, 0, 0, 0, 0, 0]), '#minigame/who/r/00000000')
})

test('bỏ cầu thủ thiếu dữ liệu hoặc OVR thấp', () => {
  const pool = eligibleWhoPlayers([...PLAYERS, { id: 99, name: '', position: 'FORWARD', fc27Overall: 80, club: 'X' }, null])
  assert.ok(pool.every(player => player.fc27Overall >= 70))
  assert.ok(!pool.some(player => player.name === 'Alex Cairns'))
  assert.equal(pool.length, PLAYERS.length - 1)
})

test('câu 1 quyết định tuyến chính', () => {
  assert.equal(buildProfile([3, 3, 0, 0, 0, 0, 2, 1]).group, 'GK')
  assert.equal(buildProfile([2, 0, 2, 0, 0, 0, 1, 1]).group, 'DEF')
  assert.equal(buildProfile([0, 2, 1, 2, 0, 0, 1, 0]).group, 'FWD')
  assert.equal(buildProfile([1, 1, 0, 3, 0, 1, 1, 3]).group, 'MID')
})

test('thủ môn chọn khung thành ra thủ môn', () => {
  const result = pickResult(PLAYERS, [3, 3, 0, 0, 0, 0, 2, 1], NOW)
  assert.equal(result.player.position, 'GOALKEEPER')
  assert.equal(result.archetypeKey, 'KEEPER')
})

test('tiền đạo thích ghi bàn, cao to ra một số 9', () => {
  const result = pickResult(PLAYERS, [0, 2, 1, 2, 0, 0, 1, 0], NOW)
  assert.equal(result.player.position, 'FORWARD')
  assert.equal(result.archetypeKey, 'STRIKER')
})

test('tiền vệ kiến tạo, chân trái ra người chơi chân trái ở giữa sân', () => {
  const ranked = rankPlayers(PLAYERS, [1, 1, 0, 3, 1, 1, 1, 3], NOW)
  const top3 = ranked.slice(0, 3).map(item => item.player)
  assert.ok(top3.every(player => player.position === 'MIDFIELDER'))
  assert.ok(top3.some(player => player.preferredFoot === 'LEFT'))
})

test('hậu vệ thích dâng cánh ra hậu vệ biên', () => {
  const result = pickResult(PLAYERS, [2, 1, 0, 1, 1, 1, 1, 1], NOW)
  assert.equal(result.player.position, 'DEFENDER')
})

test('cùng câu trả lời luôn ra cùng một người', () => {
  const answers = [0, 2, 3, 1, 1, 2, 0, 2]
  const first = pickResult(PLAYERS, answers, NOW)
  const second = pickResult([...PLAYERS].reverse(), answers, NOW)
  assert.equal(first.player.id, second.player.id)
})

test('mọi tổ hợp câu trả lời đều ra một kết quả có lời phán', () => {
  const sizes = QUESTIONS.map(question => question.options.length)
  const total = sizes.reduce((product, size) => product * size, 1)
  const seen = new Set()
  for (let index = 0; index < total; index += 1) {
    let rest = index
    const answers = sizes.map(size => { const value = rest % size; rest = Math.floor(rest / size); return value })
    const result = pickResult(PLAYERS, answers, NOW)
    assert.ok(result, `không có kết quả cho ${answers.join('')}`)
    assert.ok(ARCHETYPES[result.archetypeKey])
    assert.ok(result.reasons.length <= 3 && result.tags.length <= 3)
    seen.add(result.player.id)
  }
  assert.ok(seen.size >= 15, `chỉ ${seen.size} cầu thủ khác nhau xuất hiện`)
})

test('không có dữ liệu thì không có kết quả', () => {
  assert.equal(pickResult([], [0, 0, 0, 0, 0, 0, 0, 0], NOW), null)
  assert.equal(pickResult(PLAYERS, [0, 0], NOW), null)
})

test('vai trò theo vị trí chính', () => {
  const profile = buildProfile([1, 0, 2, 0, 0, 1, 1, 1])
  assert.equal(archetypeFor(PLAYERS[15], profile), 'ANCHOR')
  assert.equal(archetypeFor(PLAYERS[1], profile), 'MAESTRO')
  assert.equal(archetypeFor(PLAYERS[2], profile), 'WINGER')
  assert.equal(archetypeFor(PLAYERS[5], profile), 'FULLBACK')
  assert.equal(archetypeFor(PLAYERS[4], profile), 'WALL')
})

test('xuống dòng lời phán trên thẻ không vượt số dòng', async () => {
  const { wrapText, cardFileName } = await import('./whoCard.js')
  const measure = text => text.length * 10
  const lines = wrapText(measure, 'một hai ba bốn năm sáu bảy tám chín mười mười một mười hai', 100, 2)
  assert.equal(lines.length, 2)
  assert.ok(lines.every(line => measure(line) <= 100))
  assert.ok(lines[1].endsWith('…'))
  assert.deepEqual(wrapText(measure, 'ngắn thôi', 300, 3), ['ngắn thôi'])
  assert.equal(cardFileName({ name: 'Antonín Kinský' }, 'feed'), 'prismaxi-ban-la-antonin-kinsky-4x5.png')
})

test('không bốc trúng người khớp kém hơn hẳn người đứng đầu', () => {
  const result = pickResult(PLAYERS, [0, 2, 1, 2, 0, 0, 1, 0], NOW)
  assert.equal(result.player.name, 'Alexander Isak')
  assert.ok(!result.tags.includes('Ngôi sao') || result.player.fc27Overall >= 83)
})

test('chân thuận nằm trong hồ sơ cầu thủ, không lẫn vào nhãn giống bạn', () => {
  assert.deepEqual(playerFacts({ preferredFoot: 'BOTH', heightCm: 182, shirtNumber: 9 }), ['Thuận hai chân', 'Cao 182 cm', 'Áo số 9'])
  assert.deepEqual(playerFacts({ preferredFoot: null, heightCm: null, shirtNumber: null }), [])
  for (let code = 0; code < 200; code += 1) {
    const answers = QUESTIONS.map((question, index) => (code * (index + 3)) % question.options.length)
    const result = pickResult(PLAYERS, answers, NOW)
    assert.ok(!result.tags.some(tag => /chân/i.test(tag)))
    assert.deepEqual(result.facts, playerFacts(result.player))
  }
})

test('vị trí hiện bằng tiếng Việt', () => {
  assert.equal(positionLabel({ primaryPosition: 'ST', position: 'FORWARD' }), 'Tiền đạo cắm')
  assert.equal(positionLabel({ primaryPosition: 'XYZ', position: 'DEFENDER' }), 'Hậu vệ')
  assert.equal(positionLabel({}), '')
})
