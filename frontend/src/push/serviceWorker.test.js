import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs/promises'
import vm from 'node:vm'

const ORIGIN = 'https://prismaxi.vercel.app'
const source = await fs.readFile(new URL('../../public/sw.js', import.meta.url), 'utf8')

/** Runs public/sw.js against a fake ServiceWorkerGlobalScope and records what it does. */
function load({ windows = [], fetch = async () => { throw new Error('offline') },
  subscribe = async () => { throw new Error('push service unavailable') } } = {}) {
  const handlers = {}
  const shown = []
  const opened = []
  const self = {
    location: { origin: ORIGIN, href: `${ORIGIN}/sw.js` },
    addEventListener: (type, handler) => { handlers[type] = handler },
    registration: {
      showNotification: async (title, options) => { shown.push({ title, options }) },
      pushManager: { subscribe },
    },
    clients: {
      matchAll: async () => windows,
      openWindow: async url => { opened.push(url) },
    },
  }
  vm.runInNewContext(source, { self, URL, fetch, console, Uint8Array, atob })
  const dispatch = async (type, event) => {
    let work = Promise.resolve()
    handlers[type]({ ...event, waitUntil: promise => { work = promise } })
    await work
  }
  return { handlers, shown, opened, dispatch }
}

const pushEvent = data => ({ data: data === undefined ? null : { text: () => data } })

function windowClient(url) {
  const client = { url, focused: false, messages: [], type: 'window',
    focus: async () => { client.focused = true; return client },
    postMessage: message => client.messages.push(message) }
  return client
}

test('the worker listens only to push events: no fetch handler, so nothing is cached or intercepted', () => {
  const { handlers } = load()
  assert.deepEqual(Object.keys(handlers).sort(), ['notificationclick', 'push', 'pushsubscriptionchange'])
  assert.doesNotMatch(source, /caches\./)
})

test('a good payload is shown with its title, body, tag, renotify, icon, badge and link', async () => {
  const sw = load()
  await sw.dispatch('push', pushEvent(JSON.stringify({ type: 'GOAL', title: 'Bàn thắng! MU 1 – 0 NFO',
    body: 'Phút 24', url: '/#matches/900?season=2026', tag: 'match-900' })))
  assert.equal(sw.shown.length, 1)
  const { title, options } = sw.shown[0]
  assert.equal(title, 'Bàn thắng! MU 1 – 0 NFO')
  assert.equal(options.body, 'Phút 24')
  assert.equal(options.tag, 'match-900')
  assert.equal(options.renotify, true)
  assert.match(options.icon, /^\/icons\/.+\.png$/)
  assert.match(options.badge, /^\/icons\/.+\.png$/)
  assert.equal(options.data.url, `${ORIGIN}/#matches/900?season=2026`)
})

test('after showing it, every open prismaXI page is told a message arrived, other sites are not', async () => {
  const foreign = windowClient('https://elsewhere.test/')
  const tab = windowClient(`${ORIGIN}/#clubs`)
  const other = windowClient(`${ORIGIN}/#matches?season=2026`)
  const sw = load({ windows: [foreign, tab, other] })
  await sw.dispatch('push', pushEvent(JSON.stringify({ type: 'RED_CARD', title: 'Thẻ đỏ! Murillo',
    body: 'Man Utd 1 – 0 Nottingham Forest · 50’', url: '/#matches/900?season=2026', tag: 'match-900' })))
  assert.equal(sw.shown.length, 1)
  for (const page of [tab, other]) assert.deepEqual(JSON.parse(JSON.stringify(page.messages)), [{ type: 'prismaxi:push' }])
  assert.deepEqual(foreign.messages, [])
  assert.equal(tab.focused, false, 'nothing is focused or opened by a push')
})

test('the notification is shown even when telling the pages fails', async () => {
  const broken = load({ windows: [{ url: `${ORIGIN}/`, postMessage: () => { throw new Error('gone') } }] })
  await broken.dispatch('push', pushEvent(JSON.stringify({ title: 'X', body: 'Y', url: '/', tag: 't' })))
  assert.equal(broken.shown.length, 1)
})

test('a broken or empty payload still shows a notification that opens the home page', async () => {
  for (const data of ['{not json', 'null', '[]', JSON.stringify({ title: 42 }), undefined]) {
    const sw = load()
    await sw.dispatch('push', pushEvent(data))
    assert.equal(sw.shown.length, 1, String(data))
    assert.equal(sw.shown[0].title, 'prismaXI')
    assert.equal(sw.shown[0].options.data.url, `${ORIGIN}/`)
    assert.equal(sw.shown[0].options.renotify, true)
    assert.ok(sw.shown[0].options.tag)
  }
})

test('a cross-origin link in the payload is replaced by the home page', async () => {
  const sw = load()
  await sw.dispatch('push', pushEvent(JSON.stringify({ title: 'X', body: 'Y', url: 'https://evil.test/#x', tag: 't' })))
  assert.equal(sw.shown[0].options.data.url, `${ORIGIN}/`)
  const other = load()
  await other.dispatch('push', pushEvent(JSON.stringify({ title: 'X', body: 'Y', url: 'javascript:alert(1)', tag: 't' })))
  assert.equal(other.shown[0].options.data.url, `${ORIGIN}/`)
})

test('click closes the notification, focuses an open prismaXI tab and sends it the link', async () => {
  const foreign = windowClient('https://elsewhere.test/')
  const tab = windowClient(`${ORIGIN}/#matches?season=2026`)
  const sw = load({ windows: [foreign, tab] })
  let closed = false
  await sw.dispatch('notificationclick', { notification: { close: () => { closed = true },
    data: { url: `${ORIGIN}/#matches/900?season=2026&tab=fan` } } })
  assert.equal(closed, true)
  assert.equal(tab.focused, true)
  assert.equal(foreign.focused, false)
  assert.deepEqual(JSON.parse(JSON.stringify(tab.messages)), [{ type: 'prismaxi:open', url: `${ORIGIN}/#matches/900?season=2026&tab=fan` }])
  assert.deepEqual(sw.opened, [])
})

test('click without an open tab opens a new one; a cross-origin link opens the home page', async () => {
  const sw = load()
  await sw.dispatch('notificationclick', { notification: { close() {}, data: { url: 'https://evil.test/' } } })
  assert.deepEqual(sw.opened, [`${ORIGIN}/`])
  const ok = load()
  await ok.dispatch('notificationclick', { notification: { close() {}, data: { url: `${ORIGIN}/#matches/9?season=2026` } } })
  assert.deepEqual(ok.opened, [`${ORIGIN}/#matches/9?season=2026`])
})

function serverFetch(calls) {
  return async (url, init = {}) => {
    calls.push({ url, init })
    if (url === '/api/auth/csrf') return { ok: true, json: async () => ({ headerName: 'X-XSRF-TOKEN', token: 'tok' }) }
    return { ok: true, json: async () => ({}) }
  }
}
const renewed = { toJSON: () => ({ endpoint: 'https://fcm.googleapis.com/x', expirationTime: null,
  keys: { p256dh: 'P', auth: 'A' } }) }

test('a changed subscription is sent to the server with CSRF', async () => {
  const calls = []
  const sw = load({ fetch: serverFetch(calls) })
  await sw.dispatch('pushsubscriptionchange', { oldSubscription: null, newSubscription: renewed })
  const put = calls.find(call => call.url === '/api/push/subscription')
  assert.ok(put, 'the new subscription is sent')
  assert.equal(put.init.method, 'PUT')
  assert.equal(put.init.credentials, 'include')
  assert.equal(put.init.headers['X-XSRF-TOKEN'], 'tok')
  assert.deepEqual(JSON.parse(put.init.body), { endpoint: 'https://fcm.googleapis.com/x', keys: { p256dh: 'P', auth: 'A' } })
})

test('without a new subscription the worker re-subscribes with the old key', async () => {
  const calls = []
  const used = []
  const key = new Uint8Array([4, 1]).buffer
  const sw = load({ fetch: serverFetch(calls), subscribe: async options => { used.push(options); return renewed } })
  await sw.dispatch('pushsubscriptionchange', { oldSubscription: { options: { applicationServerKey: key } }, newSubscription: null })
  assert.equal(used.length, 1)
  assert.equal(used[0].userVisibleOnly, true)
  assert.equal(used[0].applicationServerKey, key)
  assert.ok(calls.some(call => call.url === '/api/push/subscription'))
})

test('when re-subscribing fails the worker gives up quietly; the next page load repairs it', async () => {
  const calls = []
  const sw = load({ fetch: serverFetch(calls) })
  await sw.dispatch('pushsubscriptionchange', { oldSubscription: { options: { applicationServerKey: new ArrayBuffer(1) } },
    newSubscription: null })
  assert.equal(calls.some(call => call.url === '/api/push/subscription'), false)
})
