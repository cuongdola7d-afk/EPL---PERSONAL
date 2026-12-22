import { clubInk, formatMark, mean, scoreTone } from './fanRating.js'

// Share image: the mockup's 390 × 693 card drawn at 1080 × 1920 (scale 1080 / 390).
const WIDTH = 1080
const HEIGHT = 1920
const K = WIDTH / 390
const FONT = '"Be Vietnam Pro", Inter, system-ui, sans-serif'

async function waitForFonts() {
  if (!document.fonts?.load) return
  const sample = 'Tôi chấm Đội ắ 0123456789'
  try {
    await Promise.all(['400', '700', '800'].map(weight => document.fonts.load(`${weight} 40px "Be Vietnam Pro"`, sample)))
    await document.fonts.ready
  } catch { /* fall back to system fonts rather than failing the image */ }
}

async function loadLogo() {
  try {
    const response = await fetch('/prismaxi-logo.svg')
    if (!response.ok) return null
    // The SVG has only a viewBox; give it an intrinsic size so every browser can draw it on canvas.
    const text = (await response.text()).replace('<svg ', '<svg width="200" height="180" ')
    const url = URL.createObjectURL(new Blob([text], { type: 'image/svg+xml' }))
    const image = new Image()
    image.src = url
    await image.decode()
    return { image, release: () => URL.revokeObjectURL(url) }
  } catch {
    return null
  }
}

function roundRect(ctx, x, y, width, height, radius) {
  ctx.beginPath()
  ctx.roundRect(x, y, width, height, radius)
}

/**
 * entries: [{ name, score|null, across (0..1), row }], rows: number of lines (GK = row 0).
 * Returns a PNG Blob.
 */
export async function drawShareImage({ teamName, clubColor, matchLine, entries, rows }) {
  await waitForFonts()
  const logo = await loadLogo()
  const canvas = document.createElement('canvas')
  canvas.width = WIDTH
  canvas.height = HEIGHT
  const ctx = canvas.getContext('2d')
  ctx.scale(K, K)

  // Pitch stripes.
  for (let y = 0; y < 693; y += 70) {
    ctx.fillStyle = (y / 70) % 2 ? '#2b7844' : '#236b3a'
    ctx.fillRect(0, y, 390, 70)
  }

  // Header: club colour with text at 4.5:1 or better.
  const ink = clubInk(clubColor)
  ctx.fillStyle = ink.background
  ctx.fillRect(0, 0, 390, 128)
  ctx.fillStyle = ink.color
  ctx.textBaseline = 'alphabetic'
  ctx.font = `800 29px ${FONT}`
  ctx.fillText('Tôi chấm', 22, 42, 250)
  ctx.fillText(teamName, 22, 78, 250)
  ctx.font = `400 16px ${FONT}`
  ctx.fillText(matchLine, 22, 104, 250)
  const scores = entries.map(entry => entry.score).filter(value => value != null)
  const average = mean(scores)
  ctx.font = `800 68px ${FONT}`
  ctx.textAlign = 'right'
  ctx.fillText(average == null ? '–' : average.toFixed(1), 368, 88)
  ctx.textAlign = 'left'

  // Players on a vertical pitch: own goal at the bottom, team's left on the left.
  for (const entry of entries) {
    const along = rows > 1 ? 91 - entry.row * 79 / (rows - 1) : 50
    const top = 86 + along * 5.15
    const centre = Math.min(Math.max(entry.across * 390, 44), 346)
    roundRect(ctx, centre - 25, top, 50, 50, 16)
    ctx.fillStyle = entry.score == null ? '#dfe9e6' : scoreTone(entry.score)
    ctx.fill()
    ctx.lineWidth = 3
    ctx.strokeStyle = '#ffffff'
    ctx.stroke()
    ctx.fillStyle = '#10201c'
    ctx.font = `800 25px ${FONT}`
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.fillText(entry.score == null ? '–' : formatMark(entry.score), centre, top + 26)
    ctx.font = `700 13px ${FONT}`
    const width = Math.min(ctx.measureText(entry.name).width, 82) + 14
    roundRect(ctx, centre - width / 2, top + 54, width, 19, 7)
    ctx.fillStyle = '#0c2a1c'
    ctx.fill()
    ctx.fillStyle = '#ffffff'
    ctx.fillText(entry.name, centre, top + 64, 82)
    ctx.textAlign = 'left'
    ctx.textBaseline = 'alphabetic'
  }

  // Footer with the existing prismaXI logo.
  ctx.fillStyle = '#0a171d'
  ctx.fillRect(0, 649, 390, 44)
  ctx.fillStyle = '#ffffff'
  ctx.font = `700 14px ${FONT}`
  ctx.textBaseline = 'middle'
  let x = 22
  if (logo) {
    ctx.drawImage(logo.image, x, 657, 31, 28)
    x += 37
    logo.release()
  }
  ctx.fillText('prismaXI', x, 671)
  ctx.textAlign = 'right'
  ctx.fillText('prismaxi.vercel.app', 368, 671)

  return new Promise((resolve, reject) => canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('Không tạo được ảnh.')), 'image/png'))
}
