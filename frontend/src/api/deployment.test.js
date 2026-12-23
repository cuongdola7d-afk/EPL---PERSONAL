import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs/promises'

test('Vercel routes API before SPA fallback and injects only an environment-backed request secret', async () => {
  const config = JSON.parse(await fs.readFile(new URL('../../vercel.json', import.meta.url), 'utf8'))
  const api = config.routes[0]
  const path = '/api/auth/google/callback'
  const match = new RegExp(`^${api.src}$`).exec(path)
  assert.equal(api.dest.replace('$1', match[1]), 'https://epl-personal.onrender.com' + path)
  assert.deepEqual(api.transforms, [{
    type: 'request.headers', op: 'set', target: { key: 'x-prismaxi-proxy-secret' },
    args: '$PREMIERHUB_AUTH_PROXY_SECRET', env: ['PREMIERHUB_AUTH_PROXY_SECRET'],
  }])
  assert.equal(api.headers['Vercel-CDN-Cache-Control'], 'no-store')
  assert.equal(api.headers['x-vercel-enable-rewrite-caching'], '0')
  assert.ok(!Object.keys(api.headers).some(key => key.toLowerCase().includes('secret')))
  assert.equal(config.routes[1].handle, 'filesystem')
  assert.equal(config.routes.at(-1).dest, '/index.html')
})

test('Prepared Render proxy keeps the current same-origin routing, secret and cache protections', async () => {
  const current = JSON.parse(await fs.readFile(new URL('../../vercel.json', import.meta.url), 'utf8'))
  const prepared = JSON.parse(await fs.readFile(new URL('../../../docs/deployment/vercel.render.example.json', import.meta.url), 'utf8'))
  const api = prepared.routes[0]
  assert.equal(new URL(api.dest).hostname, 'your-render-service.onrender.com')
  for (const path of ['/api/auth/google/callback', '/api/fantasy/2026/me/gameweeks/6', '/api/minigame/2026/player-guess/practice/start']) {
    const match = new RegExp(`^${api.src}$`).exec(path)
    assert.equal(new URL(api.dest.replace('$1', match[1])).pathname, path)
  }
  prepared.routes[0].dest = current.routes[0].dest
  assert.deepEqual(prepared, current, 'Only the upstream destination may change at cutover')
})

test('service worker, manifest and icons are real files served before the SPA fallback', async () => {
  const config = JSON.parse(await fs.readFile(new URL('../../vercel.json', import.meta.url), 'utf8'))
  const filesystem = config.routes.findIndex(route => route.handle === 'filesystem')
  const manifest = JSON.parse(await fs.readFile(new URL('../../public/manifest.webmanifest', import.meta.url), 'utf8'))
  const icons = manifest.icons.map(icon => icon.src)
  for (const path of ['/sw.js', '/manifest.webmanifest', ...icons, '/icons/apple-touch-icon.png', '/icons/badge-96.png']) {
    for (const route of config.routes.slice(0, filesystem)) {
      assert.equal(new RegExp(`^${route.src}$`).test(path), false, `${path} must not be rewritten before the filesystem`)
    }
    await fs.access(new URL(`../../public${path}`, import.meta.url))
  }
  assert.equal(manifest.name, 'prismaXI')
  assert.equal(manifest.display, 'standalone')
  assert.equal(manifest.start_url, '/')
  assert.equal(manifest.scope, '/')
  assert.equal(manifest.theme_color, '#0a171d')
  assert.equal(manifest.background_color, '#0a171d')
  assert.deepEqual(manifest.icons.map(icon => `${icon.sizes}:${icon.purpose ?? 'any'}`),
    ['192x192:any', '512x512:any', '512x512:maskable'])
  const html = await fs.readFile(new URL('../../index.html', import.meta.url), 'utf8')
  assert.match(html, /<link rel="manifest" href="\/manifest\.webmanifest"/)
  assert.match(html, /<link rel="apple-touch-icon" href="\/icons\/apple-touch-icon\.png"/)
})
