import test from 'node:test'
import assert from 'node:assert/strict'
import {
  helpSheetFor, isReceiving, clubBellOn, matchBellDefault, matchBellOn, matchBellRequest,
  matchBellEligible, individualMatchIds, base64UrlToBytes, sameKey,
  pushVisible, badgeText, inboxTime, inboxGroups, newestInboxId, opensRatingTab, bellFromMatch,
} from './push.js'

const ANDROID = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36'
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 Version/17.4 Mobile/15E148 Safari/604.1'
const TIKTOK_IPHONE = `${IPHONE} musical_ly_33.0`
const env = (over = {}) => ({ userAgent: ANDROID, platform: 'Linux', maxTouchPoints: 5, standalone: false,
  supported: true, permission: 'default', ...over })

test('help sheet: in-app browser comes first, even on an iPhone', () => {
  assert.equal(helpSheetFor(env({ userAgent: `${ANDROID} BytedanceWebview` })), 'in-app')
  assert.equal(helpSheetFor(env({ userAgent: TIKTOK_IPHONE, supported: false })), 'in-app')
  assert.equal(helpSheetFor(env({ userAgent: `${IPHONE} Zalo`, standalone: true })), 'in-app')
})

test('help sheet: iPhone/iPad outside the home screen gets the add-to-home-screen steps', () => {
  assert.equal(helpSheetFor(env({ userAgent: IPHONE, supported: false })), 'ios-install')
  // iPadOS reports a Mac; touch points give it away.
  assert.equal(helpSheetFor(env({ userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Safari/605.1.15',
    platform: 'MacIntel', maxTouchPoints: 5, supported: true })), 'ios-install')
})

test('help sheet: iPhone from the home screen without push needs iOS 16.4', () => {
  assert.equal(helpSheetFor(env({ userAgent: IPHONE, standalone: true, supported: false })), 'ios-version')
  assert.equal(helpSheetFor(env({ userAgent: IPHONE, standalone: true, supported: true })), null)
})

test('help sheet: blocked permission, then unsupported browser, otherwise nothing', () => {
  assert.equal(helpSheetFor(env({ permission: 'denied' })), 'denied')
  assert.equal(helpSheetFor(env({ userAgent: IPHONE, standalone: true, permission: 'denied' })), 'denied')
  assert.equal(helpSheetFor(env({ supported: false })), 'unsupported')
  assert.equal(helpSheetFor(env({ permission: 'default' })), null)
  assert.equal(helpSheetFor(env({ permission: 'granted' })), null)
})

const ready = (over = {}) => ({ permission: 'granted', subscribed: true, registered: true,
  clubs: [65], matches: [], ...over })
const match = (over = {}) => ({ id: 900, homeClubId: 65, awayClubId: 351, status: 'TIMED', ...over })

test('receiving needs granted permission, a browser subscription and a registered device', () => {
  assert.equal(isReceiving(ready()), true)
  assert.equal(isReceiving(ready({ permission: 'default' })), false)
  assert.equal(isReceiving(ready({ permission: 'denied' })), false)
  assert.equal(isReceiving(ready({ subscribed: false })), false)
  assert.equal(isReceiving(ready({ registered: false })), false)
})

test('club bell is lit only for a followed club on a receiving device', () => {
  assert.equal(clubBellOn(ready(), 65), true)
  assert.equal(clubBellOn(ready(), 66), false)
  assert.equal(clubBellOn(ready({ permission: 'default' }), 65), false, 'revoked permission turns the bell off')
})

test('match bell: the default is whether either club is followed, a stored row overrides it', () => {
  assert.equal(matchBellDefault(match(), [65]), true)
  assert.equal(matchBellDefault(match(), [351]), true)
  assert.equal(matchBellDefault(match(), [1]), false)
  assert.equal(matchBellOn(ready(), match()), true)
  assert.equal(matchBellOn(ready({ matches: [{ fixtureId: 900, enabled: false }] }), match()), false)
  assert.equal(matchBellOn(ready({ clubs: [], matches: [{ fixtureId: 900, enabled: true }] }), match()), true)
  assert.equal(matchBellOn(ready({ clubs: [] }), match()), false)
  assert.equal(matchBellOn(ready({ subscribed: false }), match()), false)
})

test('match bell request: DELETE when the wish equals the default, PUT otherwise', () => {
  assert.deepEqual(matchBellRequest(match(), [65], false), { method: 'PUT', enabled: false })
  assert.deepEqual(matchBellRequest(match(), [65], true), { method: 'DELETE' })
  assert.deepEqual(matchBellRequest(match(), [], true), { method: 'PUT', enabled: true })
  assert.deepEqual(matchBellRequest(match(), [], false), { method: 'DELETE' })
})

test('match bell appears only for upcoming or live 2026/27 matches', () => {
  for (const status of ['SCHEDULED', 'TIMED', 'LIVE', 'IN_PLAY', 'PAUSED', 'EXTRA_TIME', 'PENALTY_SHOOTOUT']) {
    assert.equal(matchBellEligible(match({ status }), 2026), true, status)
  }
  for (const status of ['FINISHED', 'POSTPONED', 'CANCELLED', 'SUSPENDED', 'AWARDED']) {
    assert.equal(matchBellEligible(match({ status }), 2026), false, status)
  }
  assert.equal(matchBellEligible(match(), 2024), false)
  assert.equal(matchBellEligible(null, 2026), false)
})

test('settings list the matches switched on one by one (the server sends only unfinished ones)', () => {
  const state = ready({ matches: [{ fixtureId: 1, enabled: true }, { fixtureId: 2, enabled: false }, { fixtureId: 4, enabled: true }] })
  assert.deepEqual(individualMatchIds(state), [1, 4])
})

test('push is shown only when the server says visible === true', () => {
  assert.equal(pushVisible({ enabled: true, visible: true, vapidPublicKey: 'k' }), true)
  assert.equal(pushVisible({ enabled: true, visible: false, vapidPublicKey: 'k' }), false, 'dry run')
  assert.equal(pushVisible({ enabled: true, vapidPublicKey: 'k' }), false, 'an older server without the field')
  assert.equal(pushVisible({ enabled: false, visible: true }), false)
  assert.equal(pushVisible({ enabled: true, visible: 'true', vapidPublicKey: 'k' }), false)
  assert.equal(pushVisible(null), false)
})

test('badge: the unread count, 9+ above nine, nothing at zero', () => {
  assert.equal(badgeText(0), '')
  assert.equal(badgeText(1), '1')
  assert.equal(badgeText(9), '9')
  assert.equal(badgeText(10), '9+')
  assert.equal(badgeText(250), '9+')
  assert.equal(badgeText(undefined), '')
})

// 27/12 23:54 in Vietnam is 16:54 UTC.
const NOW = new Date('2026-12-27T16:58:00Z') // 23:58 on 27/12 in Vietnam

test('inbox time: today in Vietnam shows the time, an earlier day the date', () => {
  assert.equal(inboxTime('2026-12-27T16:54:00Z', NOW), '23:54')
  assert.equal(inboxTime('2026-12-26T17:05:00Z', NOW), '00:05', 'after midnight in Vietnam is today')
  assert.equal(inboxTime('2026-12-26T16:59:00Z', NOW), '26/12', 'just before midnight in Vietnam is yesterday')
  assert.equal(inboxTime('2026-11-02T08:00:00Z', NOW), '02/11')
})

const stack = (fixtureId, ...times) => ({ fixtureId, home: { id: 1, name: 'A' }, away: { id: 2, name: 'B' },
  items: times.map((createdAt, i) => ({ id: fixtureId * 10 + i, createdAt, read: false })) })

test('inbox groups: "Hôm nay" then "Trước đó", by each match\'s newest message, order kept', () => {
  const matches = [stack(1, '2026-12-27T16:54:00Z', '2026-12-26T10:00:00Z'), stack(2, '2026-12-26T12:00:00Z'),
    stack(3, '2026-12-20T12:00:00Z')]
  assert.deepEqual(inboxGroups(matches, NOW).map(group => [group.label, group.matches.map(m => m.fixtureId)]),
    [['Hôm nay', [1]], ['Trước đó', [2, 3]]])
  assert.deepEqual(inboxGroups([stack(2, '2026-12-26T12:00:00Z')], NOW).map(group => group.label), ['Trước đó'])
  assert.deepEqual(inboxGroups([], NOW), [])
})

test('newest inbox id is the first message of the first match (the server sorts newest first)', () => {
  assert.equal(newestInboxId({ unread: 2, matches: [stack(3, '2026-12-27T16:54:00Z'), stack(1, '2026-12-26T12:00:00Z')] }), 30)
  assert.equal(newestInboxId({ unread: 0, matches: [] }), null)
  assert.equal(newestInboxId(null), null)
})

test('only "Hết trận" with the rating tab gets the "Chấm điểm" button', () => {
  assert.equal(opensRatingTab({ type: 'FULL_TIME', url: '/#matches/9?season=2026&tab=fan' }), true)
  assert.equal(opensRatingTab({ type: 'FULL_TIME', url: '/#matches/9?season=2026' }), false, '"Xem lại trận đấu"')
  assert.equal(opensRatingTab({ type: 'GOAL', url: '/#matches/9?season=2026&tab=fan' }), false)
})

test('a bell of /me becomes the match shape the bell rules use', () => {
  assert.deepEqual(bellFromMatch({ fixtureId: 9, enabled: true, home: { id: 65, name: 'Manchester United FC' },
    away: { id: 351, name: 'Nottingham Forest FC' } }),
  { id: 9, homeClubId: 65, awayClubId: 351, homeClub: 'Manchester United FC', awayClub: 'Nottingham Forest FC', status: 'TIMED' })
})

test('VAPID keys compare as bytes', () => {
  const key = 'BAECAwQ'
  assert.deepEqual([...base64UrlToBytes(key)], [4, 1, 2, 3, 4])
  assert.equal(sameKey(new Uint8Array([4, 1, 2, 3, 4]).buffer, key), true)
  assert.equal(sameKey(new Uint8Array([4, 1, 2, 3, 5]).buffer, key), false)
  assert.equal(sameKey(null, key), false)
})
