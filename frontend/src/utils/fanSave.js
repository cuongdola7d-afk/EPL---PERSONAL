// How the share image can be saved on this device. Pure: tests pass a fake environment.
//
// download   : Android Chrome, desktop: <a download> works.
// share      : iPhone/iPad Safari: navigator.share with the file, the user picks "Lưu hình ảnh".
// hold       : in-app browsers (and iOS without file sharing): long-press the <img>.
// screenshot : TikTok's in-app browser: long-press does not save there either (tested on Android).

const IN_APP = [
  ['tiktok', /musical_ly|trill_|BytedanceWebview|Bytedance|TikTok/i],
  ['messenger', /Messenger|FBAN\/MessengerForiOS|FB_IAB\/Orca|MessengerLite/i],
  ['facebook', /FBAN|FBAV|FB_IAB|FBIOS|FB4A/],
  ['instagram', /Instagram/i],
  ['zalo', /Zalo/i],
]

export const SAVE_HINTS = {
  hold: 'Nhấn giữ vào ảnh để lưu',
  screenshot: 'Chụp màn hình để lưu ảnh',
}

/** 'tiktok' | 'messenger' | 'facebook' | 'instagram' | 'zalo' | null */
export function inAppBrowser(userAgent = '') {
  return IN_APP.find(([, pattern]) => pattern.test(userAgent))?.[0] ?? null
}

/** iPhone, iPod, iPad, including iPadOS that reports itself as a Mac (touch points give it away). */
export function isAppleMobile({ userAgent = '', platform = '', maxTouchPoints = 0 } = {}) {
  if (/iPhone|iPad|iPod/.test(userAgent)) return true
  return (platform === 'MacIntel' || /Macintosh/.test(userAgent)) && maxTouchPoints > 1
}

/** env: { userAgent, platform, maxTouchPoints, canShareFiles } → 'download' | 'share' | 'hold' | 'screenshot' */
export function saveMethod(env = {}) {
  const app = inAppBrowser(env.userAgent)
  if (app === 'tiktok') return 'screenshot'
  if (app) return 'hold'
  if (isAppleMobile(env)) return env.canShareFiles ? 'share' : 'hold'
  return 'download'
}

/** In-app browsers get a data URL for the preview (blob: URLs are often not savable there). */
export const previewNeedsDataUrl = method => method === 'hold' || method === 'screenshot'

/** The real browser environment, read once when the image is ready. */
export function browserEnvironment(file) {
  const nav = typeof navigator === 'undefined' ? {} : navigator
  let canShareFiles = false
  try { canShareFiles = typeof nav.share === 'function' && Boolean(nav.canShare?.({ files: [file] })) } catch { canShareFiles = false }
  return { userAgent: nav.userAgent ?? '', platform: nav.platform ?? '', maxTouchPoints: nav.maxTouchPoints ?? 0, canShareFiles }
}

/**
 * Calls navigator.share right away (inside the click). Resolves 'shared', 'cancelled' (user closed the
 * sheet: no error shown) or 'failed' (caller falls back to long-press).
 */
export function shareFile(file, share = navigator.share?.bind(navigator)) {
  let pending
  try {
    pending = share({ files: [file] })
  } catch {
    return Promise.resolve('failed')
  }
  return Promise.resolve(pending).then(() => 'shared', error => (error?.name === 'AbortError' ? 'cancelled' : 'failed'))
}
