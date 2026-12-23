// Thin wrappers around the browser push APIs. Kept apart from the pure rules in utils/push.js.
import { base64UrlToBytes, sameKey } from '../utils/push.js'

export function pushSupported() {
  return typeof window !== 'undefined' && 'serviceWorker' in navigator && 'PushManager' in window &&
    'Notification' in window
}

export function currentPermission() {
  return typeof Notification === 'undefined' ? 'default' : Notification.permission
}

export function deviceEnvironment() {
  return {
    userAgent: navigator.userAgent ?? '',
    platform: navigator.platform ?? '',
    maxTouchPoints: navigator.maxTouchPoints ?? 0,
    standalone: window.matchMedia?.('(display-mode: standalone)').matches || navigator.standalone === true,
    supported: pushSupported(),
    permission: currentPermission(),
  }
}

/** Must run synchronously inside the click: browsers (and iOS) only prompt from a user gesture. */
export function askPermission() {
  if (Notification.permission === 'granted' || Notification.permission === 'denied') {
    return Promise.resolve(Notification.permission)
  }
  return Notification.requestPermission()
}

export function registerWorker() {
  return navigator.serviceWorker.register('/sw.js', { scope: '/' })
}

/** The browser's subscription for this VAPID key, or null (one for an old key does not count). */
export async function currentSubscription(vapidKey) {
  const registration = await navigator.serviceWorker.getRegistration('/')
  const subscription = await registration?.pushManager.getSubscription()
  return subscription && sameKey(subscription.options?.applicationServerKey, vapidKey) ? subscription : null
}

const SUBSCRIBE_TIMEOUT_MS = 30000

/** Subscribes with the current key, dropping a subscription made with an older key first. */
export function subscribe(vapidKey) {
  // The push service can hang (seen with a fresh Chrome profile); give up so the button never stays locked.
  let timer
  const timeout = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error('push subscribe timed out')), SUBSCRIBE_TIMEOUT_MS)
  })
  return Promise.race([subscribeNow(vapidKey), timeout]).finally(() => clearTimeout(timer))
}

async function subscribeNow(vapidKey) {
  const registration = await navigator.serviceWorker.ready
  const existing = await registration.pushManager.getSubscription()
  if (existing && sameKey(existing.options?.applicationServerKey, vapidKey)) return existing
  if (existing) await existing.unsubscribe()
  return registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: base64UrlToBytes(vapidKey) })
}

/** Opens a same-origin link of a notification (hash routing); the same link again re-applies the route. */
export function openLink(url) {
  let target
  try { target = new URL(url, window.location.origin) } catch { return }
  if (target.origin !== window.location.origin) return
  if (target.pathname !== window.location.pathname) window.location.assign(target.href)
  else if (target.hash === window.location.hash) window.dispatchEvent(new HashChangeEvent('hashchange'))
  else window.location.hash = target.hash
}
