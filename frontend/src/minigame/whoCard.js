// Vẽ thẻ kết quả "Bạn là cầu thủ nào" bằng canvas gốc của trình duyệt (không thêm thư viện).
// Không dùng ảnh thật của cầu thủ: chỉ màu CLB, tên và số in trên mặt sau áo đấu.
import { clubVisual } from '../utils/matchView.js'
import { positionLabel } from './whoAreYou.js'

export const CARD_SIZES = {
  story: { width: 1080, height: 1920, label: '9:16' },
  feed: { width: 1080, height: 1350, label: '4:5' },
}

const FONT = '"Be Vietnam Pro", "Inter", "Segoe UI", system-ui, -apple-system, "Helvetica Neue", Arial, sans-serif'
const SHIRT_FONT = '"Barlow Condensed", "Arial Narrow", "Be Vietnam Pro", sans-serif'

// Tên in sau lưng áo: họ (chữ cuối), viết hoa, như áo đấu thật.
export function jerseyName(name) {
  const parts = String(name ?? '').trim().split(/\s+/).filter(Boolean)
  return (parts.at(-1) ?? '').toLocaleUpperCase('vi')
}

// Màu chữ trên áo: áo sáng (như vàng Leeds) thì chữ tối, còn lại chữ trắng.
export function jerseyInk(hex) {
  const match = /^#?([0-9a-f]{6})$/i.exec(String(hex ?? ''))
  if (!match) return '#ffffff'
  const value = parseInt(match[1], 16)
  const channel = shift => {
    const c = ((value >> shift) & 255) / 255
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
  }
  const luminance = 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
  return luminance > 0.33 ? '#0a171d' : '#ffffff'
}

// Đường viền áo (nhìn từ phía sau), toạ độ theo tỉ lệ khung; dùng chung cho CSS và canvas.
export const SHIRT_POINTS = [
  [0.27, 0], [0.37, 0], [0.42, 0.04], [0.58, 0.04], [0.63, 0], [0.73, 0], [1, 0.19], [0.89, 0.4],
  [0.8, 0.34], [0.8, 1], [0.2, 1], [0.2, 0.34], [0.11, 0.4], [0, 0.19],
]
export const SHIRT_CLIP = `polygon(${SHIRT_POINTS.map(([x, y]) => `${Math.round(x * 100)}% ${Math.round(y * 100)}%`).join(', ')})`

function roundRect(ctx, x, y, w, h, r) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

// Xuống dòng theo độ rộng; trả về các dòng (tối đa maxLines, dòng cuối có dấu …).
export function wrapText(measure, text, maxWidth, maxLines = 4) {
  const words = String(text).split(/\s+/).filter(Boolean)
  const lines = []
  let line = ''
  for (const word of words) {
    const next = line ? `${line} ${word}` : word
    if (measure(next) <= maxWidth || !line) { line = next; continue }
    lines.push(line)
    line = word
    if (lines.length === maxLines) break
  }
  if (line && lines.length < maxLines) lines.push(line)
  if (lines.length === maxLines && words.join(' ') !== lines.join(' ')) {
    let last = lines[maxLines - 1]
    while (last && measure(`${last}…`) > maxWidth) last = last.slice(0, -1)
    lines[maxLines - 1] = `${last.trimEnd()}…`
  }
  return lines
}

function fitFont(ctx, text, weight, maxSize, minSize, maxWidth, family = FONT) {
  let size = maxSize
  while (size > minSize) {
    ctx.font = `${weight} ${size}px ${family}`
    if (ctx.measureText(text).width <= maxWidth) break
    size -= 1
  }
  ctx.font = `${weight} ${size}px ${family}`
  return size
}

function setSpacing(ctx, value) {
  if ('letterSpacing' in ctx) ctx.letterSpacing = value
}

function drawLogo(ctx, x, y, size) {
  ctx.textAlign = 'left'
  ctx.font = `800 ${size}px ${FONT}`
  ctx.fillStyle = '#eaf5f2'
  ctx.fillText('prisma', x, y)
  ctx.fillStyle = '#46e2b5'
  ctx.fillText('XI', x + ctx.measureText('prisma').width, y)
}

// Mặt sau áo đấu: màu CLB, tên và số áo.
function drawShirt(ctx, x, y, w, h, color, player, nameSize, numberSize) {
  ctx.beginPath()
  SHIRT_POINTS.forEach(([px, py], index) => {
    const method = index ? 'lineTo' : 'moveTo'
    ctx[method](x + px * w, y + py * h)
  })
  ctx.closePath()
  ctx.fillStyle = color
  ctx.fill()

  const ink = jerseyInk(color)
  const cx = x + w / 2
  ctx.fillStyle = ink
  ctx.textAlign = 'center'
  setSpacing(ctx, `${(nameSize * 0.06).toFixed(1)}px`)
  fitFont(ctx, jerseyName(player.name), 800, nameSize, Math.round(nameSize * 0.5), w * 0.78, SHIRT_FONT)
  ctx.fillText(jerseyName(player.name), cx, y + h * 0.2 + nameSize * 0.75)
  setSpacing(ctx, '0px')
  const number = String(player.shirtNumber ?? '?')
  fitFont(ctx, number, 800, numberSize, Math.round(numberSize * 0.5), w * 0.56, SHIRT_FONT)
  ctx.fillText(number, cx, y + h - h * 0.13)
}

function drawPill(ctx, text, x, y, size, align = 'left') {
  ctx.font = `800 ${size}px ${FONT}`
  const w = ctx.measureText(text).width + size * 1.9
  const h = size * 2
  const left = align === 'center' ? x - w / 2 : x
  ctx.fillStyle = '#46e2b5'
  roundRect(ctx, left, y, w, h, h / 2); ctx.fill()
  ctx.fillStyle = '#05241c'
  ctx.textAlign = 'left'
  ctx.fillText(text, left + size * 0.95, y + h / 2 + size * 0.36)
  return h
}

export function playerSubtitle(player) {
  const position = positionLabel(player)
  return position ? `${player.club}, ${position.toLocaleLowerCase('vi')}` : player.club
}

const STAT_LABELS = ['Chỉ số FC 27', 'Bàn thắng', 'Kiến tạo']
function statValues(player) {
  return [player.fc27Overall, player.goals ?? 0, player.assists ?? 0].map(String)
}

// Ảnh dọc 9:16, vẽ trên khung 360×640 rồi phóng 3 lần.
function drawStory(ctx, result) {
  const { player, archetype } = result
  const club = clubVisual(player.club)
  const W = 360, H = 640, pad = 22
  ctx.fillStyle = '#0a171d'; ctx.fillRect(0, 0, W, H)
  ctx.fillStyle = `${club.color}38`; ctx.fillRect(0, 0, W, 330)
  drawLogo(ctx, pad, 38, 15)

  ctx.textAlign = 'center'
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `500 15px ${FONT}`
  ctx.fillText('Mình đá phủi giống', W / 2, 72)
  drawShirt(ctx, (W - 196) / 2, 86, 196, 212, club.color, player, 23, 112)

  let y = 344
  ctx.textAlign = 'center'
  ctx.fillStyle = '#eaf5f2'
  fitFont(ctx, player.name, 800, 32, 18, W - pad * 2)
  ctx.fillText(player.name, W / 2, y)
  y += 20
  ctx.fillStyle = '#8aa6ae'
  fitFont(ctx, playerSubtitle(player), 500, 12, 9, W - pad * 2)
  ctx.fillText(playerSubtitle(player), W / 2, y)
  y += 10
  y += drawPill(ctx, archetype.title, W / 2, y, 13, 'center') + 22

  ctx.textAlign = 'center'
  ctx.fillStyle = '#c7dbd8'
  ctx.font = `500 13px ${FONT}`
  const lines = wrapText(text => ctx.measureText(text).width, archetype.line, W - pad * 2, 4)
  lines.forEach((line, index) => ctx.fillText(line, W / 2, y + index * 19.5))
  y += (lines.length - 1) * 19.5 + 44

  const values = statValues(player)
  const colW = (W - pad * 2) / 3
  values.forEach((value, index) => {
    const cx = pad + colW * index + colW / 2
    ctx.textAlign = 'center'
    ctx.fillStyle = index === 0 ? '#46e2b5' : '#eaf5f2'
    ctx.font = `800 28px ${SHIRT_FONT}`
    ctx.fillText(value, cx, y)
    ctx.fillStyle = '#8aa6ae'
    ctx.font = `500 10px ${FONT}`
    ctx.fillText(STAT_LABELS[index], cx, y + 15)
  })

  ctx.fillStyle = '#12272f'
  roundRect(ctx, pad, H - 20 - 52, W - pad * 2, 52, 14); ctx.fill()
  ctx.textAlign = 'center'
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `700 13px ${FONT}`
  ctx.fillText('Còn bạn là cầu thủ nào?', W / 2, H - 20 - 29)
  ctx.fillStyle = '#46e2b5'
  ctx.font = `500 12px ${FONT}`
  ctx.fillText('prismaxi.vercel.app', W / 2, H - 20 - 12)
}

// Ảnh 4:5, vẽ trên khung 432×540 rồi phóng 2,5 lần.
function drawFeed(ctx, result) {
  const { player, archetype } = result
  const club = clubVisual(player.club)
  const W = 432, H = 540, pad = 24
  ctx.fillStyle = '#0a171d'; ctx.fillRect(0, 0, W, H)
  ctx.fillStyle = `${club.color}38`; ctx.fillRect(0, 0, 190, H)
  drawLogo(ctx, pad, 40, 15)

  const shirtY = 62
  drawShirt(ctx, pad, shirtY, 170, 184, club.color, player, 19, 96)

  const x = pad + 170 + 18
  const colW = W - pad - x
  ctx.textAlign = 'left'
  ctx.fillStyle = '#c7dbd8'
  ctx.font = `500 13px ${FONT}`
  let y = shirtY + 52
  ctx.fillText('Mình đá phủi giống', x, y)
  y += 34
  ctx.fillStyle = '#eaf5f2'
  fitFont(ctx, player.name, 800, 30, 16, colW)
  ctx.fillText(player.name, x, y)
  y += 20
  ctx.fillStyle = '#8aa6ae'
  ctx.font = `500 12px ${FONT}`
  const sub = wrapText(text => ctx.measureText(text).width, playerSubtitle(player), colW, 2)
  sub.forEach((line, index) => ctx.fillText(line, x, y + index * 16))
  y += (sub.length - 1) * 16 + 12
  const pillSize = fitFont(ctx, archetype.title, 800, 12, 9, colW - 24)
  drawPill(ctx, archetype.title, x, y, pillSize)

  y = shirtY + 184 + 36
  ctx.textAlign = 'left'
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `500 15px ${FONT}`
  const lines = wrapText(text => ctx.measureText(text).width, archetype.line, W - pad * 2, 4)
  lines.forEach((line, index) => ctx.fillText(line, pad, y + index * 23))
  y += (lines.length - 1) * 23 + 20

  const gap = 8
  const boxW = (W - pad * 2 - gap * 2) / 3
  statValues(player).forEach((value, index) => {
    const bx = pad + index * (boxW + gap)
    ctx.strokeStyle = 'rgba(255,255,255,0.09)'; ctx.lineWidth = 1
    roundRect(ctx, bx, y, boxW, 58, 12); ctx.stroke()
    ctx.textAlign = 'left'
    ctx.fillStyle = index === 0 ? '#46e2b5' : '#eaf5f2'
    ctx.font = `800 28px ${SHIRT_FONT}`
    ctx.fillText(value, bx + 10, y + 32)
    ctx.fillStyle = '#8aa6ae'
    ctx.font = `500 10px ${FONT}`
    ctx.fillText(STAT_LABELS[index], bx + 10, y + 48)
  })
  y += 58 + 28

  const reasons = (result.reasons ?? []).slice(0, 2)
  if (reasons.length && y + 18 + reasons.length * 20 <= H - 70) {
    ctx.textAlign = 'left'
    ctx.fillStyle = '#8aa6ae'
    ctx.font = `700 12px ${FONT}`
    ctx.fillText('Giống mình ở chỗ', pad, y)
    ctx.font = `500 13px ${FONT}`
    reasons.forEach((reason, index) => {
      const ry = y + 22 + index * 20
      ctx.fillStyle = '#46e2b5'
      ctx.beginPath(); ctx.arc(pad + 3, ry - 4, 3, 0, Math.PI * 2); ctx.fill()
      ctx.fillStyle = '#eaf5f2'
      ctx.fillText(wrapText(text => ctx.measureText(text).width, reason, W - pad * 2 - 14, 1)[0] ?? '', pad + 14, ry)
    })
  }

  ctx.fillStyle = 'rgba(255,255,255,0.09)'
  ctx.fillRect(pad, H - 58, W - pad * 2, 1)
  ctx.textAlign = 'left'
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `700 13px ${FONT}`
  ctx.fillText('Còn bạn là cầu thủ nào?', pad, H - 30)
  ctx.textAlign = 'right'
  ctx.fillStyle = '#46e2b5'
  ctx.font = `500 12px ${FONT}`
  ctx.fillText('prismaxi.vercel.app', W - pad, H - 30)
}

export function drawWhoCard(canvas, result, sizeKey = 'story') {
  const key = CARD_SIZES[sizeKey] ? sizeKey : 'story'
  const { width, height } = CARD_SIZES[key]
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  ctx.textBaseline = 'alphabetic'
  if (key === 'story') { ctx.scale(width / 360, height / 640); drawStory(ctx, result) }
  else { ctx.scale(width / 432, height / 540); drawFeed(ctx, result) }
  return canvas
}

// Chờ font của thẻ tải xong để ảnh không bị vẽ bằng font dự phòng.
export async function loadCardFonts() {
  if (typeof document === 'undefined' || !document.fonts?.load) return
  await Promise.all([
    document.fonts.load(`800 100px ${SHIRT_FONT}`),
    document.fonts.load(`800 30px ${FONT}`),
    document.fonts.load(`500 15px ${FONT}`),
  ]).catch(() => {})
}

export function cardFileName(player, sizeKey) {
  const slug = player.name.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '')
  return `prismaxi-ban-la-${slug || 'cau-thu'}-${CARD_SIZES[sizeKey]?.label.replace(':', 'x') ?? '9x16'}.png`
}
