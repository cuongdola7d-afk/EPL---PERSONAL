import test from 'node:test'
import assert from 'node:assert/strict'
import { SAVE_HINTS, inAppBrowser, isAppleMobile, previewNeedsDataUrl, saveMethod, shareFile } from './fanSave.js'

export const UA = {
  tiktokAndroid: 'Mozilla/5.0 (Linux; Android 13; SM-S911B Build/TP1A.220624.014; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.6099.193 Mobile Safari/537.36 trill_330101 JsSdk/1.0 NetType/WIFI Channel/googleplay AppName/musical_ly app_version/33.1.1 ByteLocale/vi ByteFullLocale/vi Region/VN BytedanceWebview/d8a21c6',
  tiktokIos: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 musical_ly_33.1.0 JsSdk/2.0 NetType/WIFI Channel/App Store ByteLocale/vi Region/VN',
  facebookIos: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 [FBAN/FBIOS;FBAV/450.0.0.38.108;FBBV/565432;FBDV/iPhone15,2;FBMD/iPhone;FBSN/iOS;FBSV/17.2;FBSS/3;FBLC/vi_VN;FBOP/5]',
  facebookAndroid: 'Mozilla/5.0 (Linux; Android 13; SM-S911B Build/TP1A.220624.014; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.6099.193 Mobile Safari/537.36 [FB_IAB/FB4A;FBAV/450.0.0.38.108;]',
  messengerIos: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 [FBAN/MessengerForiOS;FBAV/440.0.0.30.110;FBBV/560000;FBDV/iPhone15,2;FBMD/iPhone;FBSN/iOS;FBSV/17.2;FBSS/3;FBCR/;FBID/phone;FBLC/vi_VN;FBOP/5]',
  messengerAndroid: 'Mozilla/5.0 (Linux; Android 13; SM-S911B; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0 Mobile Safari/537.36 [FB_IAB/Orca-Android;FBAV/440.0.0.30.110;]',
  instagramIos: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Instagram 310.0.3.21.110 (iPhone15,2; iOS 17_2; vi_VN; vi; scale=3.00; 1179x2556; 545386431)',
  instagramAndroid: 'Mozilla/5.0 (Linux; Android 13; SM-S911B; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0 Mobile Safari/537.36 Instagram 310.0.0.37.328 Android (33/13; 420dpi; 1080x2340; samsung; SM-S911B; dm1q; qcom; vi_VN; 545986883)',
  zaloAndroid: 'Mozilla/5.0 (Linux; Android 13; SM-S911B; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0 Mobile Safari/537.36 Zalo android/12100621 ZaloTheme/light ZaloLanguage/vi',
  zaloIos: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Zalo iOS/526 ZaloTheme/light ZaloLanguage/vi',
  iphoneSafari: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Mobile/15E148 Safari/604.1',
  iphoneChrome: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/120.0.6099.119 Mobile/15E148 Safari/604.1',
  ipadSafari: 'Mozilla/5.0 (iPad; CPU OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Mobile/15E148 Safari/604.1',
  macSafari: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Safari/605.1.15',
  androidChrome: 'Mozilla/5.0 (Linux; Android 13; SM-S911B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.193 Mobile Safari/537.36',
  windowsChrome: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36',
}

const iphone = { platform: 'iPhone', maxTouchPoints: 5 }
const android = { platform: 'Linux armv8l', maxTouchPoints: 5 }

test('in-app browsers are recognised', () => {
  assert.equal(inAppBrowser(UA.tiktokAndroid), 'tiktok')
  assert.equal(inAppBrowser(UA.tiktokIos), 'tiktok')
  assert.equal(inAppBrowser(UA.facebookIos), 'facebook')
  assert.equal(inAppBrowser(UA.facebookAndroid), 'facebook')
  assert.equal(inAppBrowser(UA.messengerIos), 'messenger')
  assert.equal(inAppBrowser(UA.messengerAndroid), 'messenger')
  assert.equal(inAppBrowser(UA.instagramIos), 'instagram')
  assert.equal(inAppBrowser(UA.zaloAndroid), 'zalo')
  assert.equal(inAppBrowser(UA.iphoneSafari), null)
  assert.equal(inAppBrowser(UA.androidChrome), null)
})

test('TikTok, on Android and iOS, asks for a screenshot even when file sharing exists', () => {
  assert.equal(saveMethod({ userAgent: UA.tiktokAndroid, ...android, canShareFiles: true }), 'screenshot')
  assert.equal(saveMethod({ userAgent: UA.tiktokIos, ...iphone, canShareFiles: true }), 'screenshot')
})

test('other in-app browsers use long-press, never a download or share button', () => {
  for (const userAgent of [UA.facebookIos, UA.facebookAndroid, UA.messengerIos, UA.messengerAndroid,
    UA.instagramIos, UA.instagramAndroid, UA.zaloAndroid, UA.zaloIos]) {
    assert.equal(saveMethod({ userAgent, ...iphone, canShareFiles: true }), 'hold', userAgent)
  }
})

test('iPhone and iPad share the file, or fall back to long-press without file sharing', () => {
  assert.equal(saveMethod({ userAgent: UA.iphoneSafari, ...iphone, canShareFiles: true }), 'share')
  assert.equal(saveMethod({ userAgent: UA.iphoneChrome, ...iphone, canShareFiles: true }), 'share')
  assert.equal(saveMethod({ userAgent: UA.ipadSafari, platform: 'iPad', maxTouchPoints: 5, canShareFiles: true }), 'share')
  assert.equal(saveMethod({ userAgent: UA.iphoneSafari, ...iphone, canShareFiles: false }), 'hold')
})

test('iPadOS that looks like a Mac is still an iPad; a real Mac downloads', () => {
  const ipadAsMac = { userAgent: UA.macSafari, platform: 'MacIntel', maxTouchPoints: 5 }
  assert.equal(isAppleMobile(ipadAsMac), true)
  assert.equal(saveMethod({ ...ipadAsMac, canShareFiles: true }), 'share')
  assert.equal(saveMethod({ ...ipadAsMac, canShareFiles: false }), 'hold')
  assert.equal(saveMethod({ userAgent: UA.macSafari, platform: 'MacIntel', maxTouchPoints: 0, canShareFiles: true }), 'download')
})

test('Android Chrome and desktop download the file', () => {
  assert.equal(saveMethod({ userAgent: UA.androidChrome, ...android, canShareFiles: true }), 'download')
  assert.equal(saveMethod({ userAgent: UA.windowsChrome, platform: 'Win32', maxTouchPoints: 0, canShareFiles: false }), 'download')
  assert.equal(saveMethod({}), 'download')
})

test('only long-press and screenshot previews use a data URL; hints are fixed', () => {
  assert.equal(previewNeedsDataUrl('hold'), true)
  assert.equal(previewNeedsDataUrl('screenshot'), true)
  assert.equal(previewNeedsDataUrl('share'), false)
  assert.equal(previewNeedsDataUrl('download'), false)
  assert.equal(SAVE_HINTS.hold, 'Nhấn giữ vào ảnh để lưu')
  assert.equal(SAVE_HINTS.screenshot, 'Chụp màn hình để lưu ảnh')
})

test('share is called synchronously with the file; cancel is silent, other errors fall back', async () => {
  const file = { name: 'a.png' }
  let called = null
  const pending = shareFile(file, data => { called = data; return Promise.resolve() })
  assert.deepEqual(called, { files: [file] }, 'called before any await')
  assert.equal(await pending, 'shared')
  const abort = Object.assign(new Error('cancel'), { name: 'AbortError' })
  assert.equal(await shareFile(file, () => Promise.reject(abort)), 'cancelled')
  const denied = Object.assign(new Error('no'), { name: 'NotAllowedError' })
  assert.equal(await shareFile(file, () => Promise.reject(denied)), 'failed')
  assert.equal(await shareFile(file, () => { throw new TypeError('x') }), 'failed')
  assert.equal(await shareFile(file, undefined), 'failed')
})
