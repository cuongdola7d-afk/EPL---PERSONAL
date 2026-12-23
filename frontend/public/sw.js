/* prismaXI service worker: web push only. No fetch handler and no cache, so it never changes how pages load. */

const HOME = new URL('/', self.location.origin).href
const ICON = '/icons/icon-192.png'
const BADGE = '/icons/badge-96.png'

/** Same-origin absolute link, or the home page for anything else (other sites, javascript:, garbage). */
function safeUrl(value) {
  try {
    const url = new URL(value, self.location.origin)
    return url.origin === self.location.origin ? url.href : HOME
  } catch {
    return HOME
  }
}

function readPayload(data) {
  try {
    const payload = JSON.parse(data.text())
    if (payload && typeof payload === 'object' && typeof payload.title === 'string' && payload.title) return payload
  } catch {
    // fall through to the generic notification
  }
  return null
}

self.addEventListener('push', event => {
  // A push must always show something: a broken payload becomes a plain prismaXI notification.
  const payload = event.data ? readPayload(event.data) : null
  const title = payload ? payload.title : 'prismaXI'
  const options = {
    body: payload && typeof payload.body === 'string' ? payload.body : '',
    tag: payload && typeof payload.tag === 'string' && payload.tag ? payload.tag : 'prismaxi',
    renotify: true,
    icon: ICON,
    badge: BADGE,
    data: { url: payload ? safeUrl(payload.url) : HOME },
  }
  event.waitUntil(self.registration.showNotification(title, options).then(tellPages))
})

/** Open prismaXI pages reload their inbox: the count goes up and the bell rings. Best effort. */
async function tellPages() {
  try {
    const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
    for (const client of windows) {
      try {
        if (new URL(client.url).origin === self.location.origin) client.postMessage({ type: 'prismaxi:push' })
      } catch {
        // a page that went away meanwhile
      }
    }
  } catch {
    // the notification is already shown
  }
}

async function openPage(url) {
  const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  const tab = windows.find(client => {
    try { return new URL(client.url).origin === self.location.origin } catch { return false }
  })
  if (!tab) return self.clients.openWindow(url)
  await tab.focus()
  // The page routes itself (hash routing), also when it already shows this exact link.
  tab.postMessage({ type: 'prismaxi:open', url })
}

self.addEventListener('notificationclick', event => {
  event.notification.close()
  event.waitUntil(openPage(safeUrl(event.notification.data && event.notification.data.url)))
})

function keyBytes(text) {
  const base64 = text.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(text.length / 4) * 4, '=')
  return Uint8Array.from(atob(base64), char => char.charCodeAt(0))
}

async function serverKey() {
  const response = await fetch('/api/push/config', { credentials: 'include', cache: 'no-store' })
  const config = await response.json()
  if (!config || config.enabled !== true || typeof config.vapidPublicKey !== 'string') throw new Error('push disabled')
  return keyBytes(config.vapidPublicKey)
}

async function renew(event) {
  const old = event.oldSubscription
  const subscription = event.newSubscription || await self.registration.pushManager.subscribe({
    userVisibleOnly: true,
    applicationServerKey: (old && old.options && old.options.applicationServerKey) || await serverKey(),
  })
  const json = subscription.toJSON()
  const csrf = await (await fetch('/api/auth/csrf', { credentials: 'include', cache: 'no-store' })).json()
  await fetch('/api/push/subscription', {
    method: 'PUT',
    credentials: 'include',
    cache: 'no-store',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json', [csrf.headerName]: csrf.token },
    body: JSON.stringify({ endpoint: json.endpoint, keys: { p256dh: json.keys.p256dh, auth: json.keys.auth } }),
  })
}

self.addEventListener('pushsubscriptionchange', event => {
  // Best effort: when this fails, the next page load notices the lost subscription and re-subscribes.
  event.waitUntil(renew(event).catch(() => {}))
})
