import test from 'node:test'
import assert from 'node:assert/strict'
import {
  COOKIE_BLOCKED_MESSAGE, ballotSummary, clearDraft, clubInk, contrastRatio, draftKey, eventCaption, fanTabVisible,
  formatGap, formatMark, gapLabel, judgeTitle, keyToScore, loadDraft, lockBallot, nextUnrated, saveDraft, scoreTone,
} from './fanRating.js'
import { clubVisual } from './matchView.js'
import { FanRatingError } from '../api/fanRatings.js'

const CLUBS = [
  'Arsenal', 'Liverpool', 'Manchester City', 'Manchester United', 'Chelsea', 'Newcastle United', 'Aston Villa',
  'Everton', 'Bournemouth', 'Brentford', 'Brighton', 'Crystal Palace', 'Fulham', 'Leeds United', 'Sunderland',
  'Nottingham Forest', 'Tottenham Hotspur', 'Ipswich Town', 'Hull City', 'Coventry City',
]

function memoryStorage() {
  const data = new Map()
  return {
    data,
    getItem: key => (data.has(key) ? data.get(key) : null),
    setItem: (key, value) => data.set(key, String(value)),
    removeItem: key => data.delete(key),
  }
}

test('score colours follow 5/7/9 thresholds', () => {
  assert.equal(scoreTone(4.5), '#ff8a80')
  assert.equal(scoreTone(5), '#ffb561')
  assert.equal(scoreTone(7), '#5fe0b0')
  assert.equal(scoreTone(9), '#6fb1ff')
  assert.equal(scoreTone(null), null)
})

test('marks and gaps are formatted with one decimal and a real minus sign', () => {
  assert.equal(formatMark(8), '8')
  assert.equal(formatMark(7.5), '7.5')
  assert.equal(formatGap(1.24), '+1.2')
  assert.equal(formatGap(-0.8), '−0.8')
  assert.equal(formatGap(0.01), '0.0')
})

test('keyboard maps 1–9, 0 = 10 and Shift = .5', () => {
  assert.equal(keyToScore({ code: 'Digit7' }), 7)
  assert.equal(keyToScore({ code: 'Digit7', shiftKey: true }), 7.5)
  assert.equal(keyToScore({ code: 'Digit0' }), 10)
  assert.equal(keyToScore({ code: 'Digit0', shiftKey: true }), 10)
  assert.equal(keyToScore({ code: 'Numpad3' }), 3)
  assert.equal(keyToScore({ code: 'KeyA' }), null)
})

test('next unrated player cycles forward and stays when all are rated', () => {
  assert.equal(nextUnrated([1, 2, 3], { 1: 7 }, 1), 2)
  assert.equal(nextUnrated([1, 2, 3], { 1: 7, 3: 6 }, 3), 2)
  assert.equal(nextUnrated([1, 2, 3], { 1: 7, 2: 6, 3: 6 }, 2), 2)
})

test('gap labels follow 0.5 / 1.5 / 3 thresholds', () => {
  assert.equal(gapLabel(0.4), 'Đồng ý')
  assert.equal(gapLabel(-0.5), 'Hơi khắt khe')
  assert.equal(gapLabel(1.4), 'Hơi ưu ái')
  assert.equal(gapLabel(-1.5), 'Khắt khe')
  assert.equal(gapLabel(2.9), 'Ưu ái')
  assert.equal(gapLabel(3), 'Quá ưu ái')
  assert.equal(gapLabel(-3.5), 'Quá khắt khe')
})

test('card caption drops the count for a single card and keeps it from 2', () => {
  assert.equal(eventCaption('1 thẻ vàng'), 'Thẻ vàng')
  assert.equal(eventCaption('1 kiến tạo, 1 thẻ vàng'), '1 kiến tạo, thẻ vàng')
  assert.equal(eventCaption('1 thẻ đỏ'), 'Thẻ đỏ')
  assert.equal(eventCaption('2 thẻ vàng thành thẻ đỏ'), '2 thẻ vàng thành thẻ đỏ')
  assert.equal(eventCaption('2 bàn'), '2 bàn')
  assert.equal(eventCaption(''), '')
})

test('judge title uses −1 / +1 boundaries', () => {
  assert.equal(judgeTitle(-1), 'Giám khảo khó tính')
  assert.equal(judgeTitle(1), 'Giám khảo dễ tính')
  assert.equal(judgeTitle(0.99), 'Giám khảo công tâm')
  assert.equal(judgeTitle(null), null)
})

test('summary compares with SofaScore and averages only players that side rated', () => {
  const mine = [{ playerId: 1, score: 8 }, { playerId: 2, score: 4 }, { playerId: 3, score: 10 }]
  const fan = new Map([[1, 7], [3, 9]])
  const sofa = new Map([[1, 7], [2, 6]])
  const summary = ballotSummary(mine, fan, sofa, new Map([[1, 'A'], [2, 'B'], [3, 'C']]))
  assert.equal(summary.myAverage, 22 / 3)
  assert.equal(summary.fanAverage, 8)
  assert.equal(summary.sofaAverage, 6.5)
  assert.equal(summary.base, 'sofa')
  // Mine on the same group (1, 2) = 6 vs SofaScore 6.5 → công tâm.
  assert.equal(summary.title, 'Giám khảo công tâm')
  assert.deepEqual(summary.rows.map(row => row.playerId), [2, 1])
  assert.equal(summary.rows[0].label, 'Khắt khe')
  assert.equal(summary.rows[0].fan, null)
  assert.equal(summary.rows[1].fan, 7)
  assert.equal(summary.best.playerId, 3)
  assert.equal(summary.worst.playerId, 2)
})

test('summary falls back to Cộng đồng (fan average) when the match has no SofaScore', () => {
  const mine = [{ playerId: 1, score: 9 }, { playerId: 2, score: 8 }]
  const summary = ballotSummary(mine, new Map([[1, 7], [2, 6.5]]), new Map())
  assert.equal(summary.base, 'fan')
  assert.equal(summary.sofaAverage, null)
  assert.equal(summary.title, 'Giám khảo dễ tính')
  assert.equal(summary.rows.length, 2)
})

test('summary hides title and comparison with neither fan nor SofaScore', () => {
  const summary = ballotSummary([{ playerId: 1, score: 3 }], new Map(), new Map())
  assert.equal(summary.base, null)
  assert.equal(summary.title, null)
  assert.equal(summary.fanAverage, null)
  assert.deepEqual(summary.rows, [])
})

test('equal gaps are sorted by Vietnamese name then id', () => {
  const mine = [{ playerId: 5, score: 7 }, { playerId: 4, score: 7 }, { playerId: 3, score: 7 }]
  const sofa = new Map([[5, 6], [4, 8], [3, 6]])
  const names = new Map([[5, 'Đức'], [4, 'Bình'], [3, 'Bình']])
  assert.deepEqual(ballotSummary(mine, new Map(), sofa, names).rows.map(row => row.playerId), [3, 4, 5])
})

test('club text colour reaches 4.5:1 for all 20 clubs', () => {
  for (const name of CLUBS) {
    const { color } = clubVisual(name)
    assert.notEqual(color, '#487783', `${name} has its own colour`)
    const ink = clubInk(color)
    assert.ok(contrastRatio(ink.background, ink.color) >= 4.5, `${name}: ${ink.background}/${ink.color}`)
  }
  assert.equal(clubInk('#e0b52c').color, '#10201c')
})

test('drafts keep only valid scores of allowed players and survive broken storage', () => {
  const storage = memoryStorage()
  saveDraft(storage, 10, 20, { 1: 7.5, 2: 11 })
  storage.setItem(draftKey(10, 20), JSON.stringify({ scores: { 1: 7.5, 2: 11, 3: 6, 9: 8 } }))
  assert.deepEqual(loadDraft(storage, 10, 20, [1, 2, 3]), { 1: 7.5, 3: 6 })
  saveDraft(storage, 10, 20, {})
  assert.equal(storage.data.size, 0)
  storage.setItem(draftKey(10, 20), '{broken')
  assert.deepEqual(loadDraft(storage, 10, 20, [1]), {})
  clearDraft(storage, 10, 20)
  const throwing = { getItem() { throw new Error('denied') }, setItem() { throw new Error('full') }, removeItem() { throw new Error('denied') } }
  assert.deepEqual(loadDraft(throwing, 10, 20, [1]), {})
  assert.doesNotThrow(() => saveDraft(throwing, 10, 20, { 1: 7 }))
  assert.doesNotThrow(() => clearDraft(throwing, 10, 20))
})

test('tab shows only when the flag is on and the match is OPEN or CLOSED', () => {
  assert.equal(fanTabVisible({ enabled: false }), false)
  assert.equal(fanTabVisible({ enabled: true, state: 'NOT_OPEN' }), false)
  assert.equal(fanTabVisible({ enabled: true, state: 'OPEN' }), true)
  assert.equal(fanTabVisible({ enabled: true, state: 'CLOSED' }), true)
  assert.equal(fanTabVisible(null), false)
})

const lockedClub = { clubId: 7, playerIds: [1], myBallot: { lockedAt: 'x', scores: [{ playerId: 1, score: 7 }] }, fan: null }
const openClub = { ...lockedClub, myBallot: null }

function flow(errors, reloads = []) {
  const calls = { submit: 0, reload: 0 }
  return {
    calls,
    submit: async () => {
      const error = errors[calls.submit++]
      if (error) throw error
      return lockedClub
    },
    reload: async () => {
      const view = reloads[calls.reload++]
      if (view instanceof Error) throw view
      return view ?? null
    },
  }
}

test('lock succeeds on the first try', async () => {
  const f = flow([])
  assert.deepEqual(await lockBallot({ clubId: 7, ...f }), { locked: true, club: lockedClub })
  assert.equal(f.calls.submit, 1)
})

test('409 ALREADY_LOCKED shows the server ballot', async () => {
  const f = flow([new FanRatingError('x', { status: 409, code: 'ALREADY_LOCKED', club: lockedClub })])
  assert.deepEqual(await lockBallot({ clubId: 7, ...f }), { locked: true, club: lockedClub })
  const g = flow([new FanRatingError('x', { status: 409, code: 'ALREADY_LOCKED' })], [{ clubs: [lockedClub] }])
  assert.deepEqual(await lockBallot({ clubId: 7, ...g }), { locked: true, club: lockedClub })
})

test('missing guest cookie reloads and resends exactly once', async () => {
  const cookie = () => new FanRatingError('x', { status: 409, code: 'GUEST_COOKIE_REQUIRED' })
  const ok = flow([cookie()])
  assert.equal((await lockBallot({ clubId: 7, ...ok })).locked, true)
  assert.deepEqual(ok.calls, { submit: 2, reload: 1 })
  const blocked = flow([cookie(), cookie(), cookie()])
  assert.deepEqual(await lockBallot({ clubId: 7, ...blocked }), { locked: false, message: COOKIE_BLOCKED_MESSAGE })
  assert.deepEqual(blocked.calls, { submit: 2, reload: 1 })
})

test('lost response trusts API 1: locked when myBallot exists, otherwise keeps scores', async () => {
  const network = () => new FanRatingError('x', { code: 'NETWORK' })
  const saved = flow([network()], [{ clubs: [lockedClub] }])
  assert.deepEqual(await lockBallot({ clubId: 7, ...saved }), { locked: true, club: lockedClub })
  const notSaved = flow([network()], [{ clubs: [openClub] }])
  assert.equal((await lockBallot({ clubId: 7, ...notSaved })).locked, false)
  const offline = flow([network()], [new Error('offline')])
  const result = await lockBallot({ clubId: 7, ...offline })
  assert.equal(result.locked, false)
  assert.match(result.message, /Kiểm tra mạng/)
  const server = flow([new FanRatingError('x', { status: 503, code: 'SERVER' })], [{ clubs: [openClub] }])
  assert.equal((await lockBallot({ clubId: 7, ...server })).locked, false)
  assert.equal(server.calls.submit, 1)
})

test('429 and CLOSED give short messages without retrying', async () => {
  const limited = flow([new FanRatingError('x', { status: 429, code: 'RATE_LIMITED', retryAfterSeconds: 120 })])
  assert.deepEqual(await lockBallot({ clubId: 7, ...limited }), { locked: false, message: 'Gửi quá nhiều lần. Thử lại sau 120 giây.' })
  assert.equal(limited.calls.submit, 1)
  const closed = flow([new FanRatingError('x', { status: 409, code: 'CLOSED' })])
  assert.deepEqual(await lockBallot({ clubId: 7, ...closed }), { locked: false, message: 'Đã hết hạn chấm điểm trận này.' })
  const other = flow([new FanRatingError('Điểm không hợp lệ.', { status: 400, code: 'INVALID_SCORES' })])
  assert.deepEqual(await lockBallot({ clubId: 7, ...other }), { locked: false, message: 'Điểm không hợp lệ.' })
})

test('abort is rethrown, not turned into a message', async () => {
  const abort = Object.assign(new Error('aborted'), { name: 'AbortError' })
  await assert.rejects(lockBallot({ clubId: 7, ...flow([abort]) }), { name: 'AbortError' })
})
