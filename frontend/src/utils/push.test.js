import test from 'node:test'
import assert from 'node:assert/strict'
import {
  helpSheetFor, isReceiving, clubBellOn, matchBellDefault, matchBellOn, matchBellRequest,
  matchBellEligible, individualMatchIds, headerCount, base64UrlToBytes, sameKey,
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

test('header counts clubs plus individually enabled matches that are not over, only when receiving', () => {
  const state = ready({ clubs: [65, 66], matches: [
    { fixtureId: 1, enabled: true }, { fixtureId: 2, enabled: false }, { fixtureId: 3, enabled: true },
    { fixtureId: 4, enabled: true }] })
  const statuses = new Map([[1, 'TIMED'], [2, 'TIMED'], [3, 'FINISHED'], [4, 'IN_PLAY']])
  assert.deepEqual(individualMatchIds(state, statuses), [1, 4])
  assert.equal(headerCount(state, statuses), 4)
  assert.equal(headerCount({ ...state, permission: 'default' }, statuses), 0)
  // Unknown status (match list not loaded yet) is not counted.
  assert.deepEqual(individualMatchIds(state, new Map()), [])
})

test('VAPID keys compare as bytes', () => {
  const key = 'BAECAwQ'
  assert.deepEqual([...base64UrlToBytes(key)], [4, 1, 2, 3, 4])
  assert.equal(sameKey(new Uint8Array([4, 1, 2, 3, 4]).buffer, key), true)
  assert.equal(sameKey(new Uint8Array([4, 1, 2, 3, 5]).buffer, key), false)
  assert.equal(sameKey(null, key), false)
})
