// Vẽ thẻ kết quả "Bạn là cầu thủ nào" bằng canvas gốc của trình duyệt (không thêm thư viện).
// Không dùng ảnh thật của cầu thủ: chỉ màu CLB, chữ viết tắt và số áo.
import { getInitials } from '../utils/initials.js'
import { clubVisual } from '../utils/matchView.js'

export const CARD_SIZES = {
  story: { width: 1080, height: 1920, label: '9:16' },
  feed: { width: 1080, height: 1350, label: '4:5' },
}

const FONT = '"Inter", "Segoe UI", system-ui, -apple-system, "Helvetica Neue", Arial, sans-serif'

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

function fitFont(ctx, text, weight, maxSize, minSize, maxWidth) {
  let size = maxSize
  while (size > minSize) {
    ctx.font = `${weight} ${size}px ${FONT}`
    if (ctx.measureText(text).width <= maxWidth) break
    size -= 4
  }
  ctx.font = `${weight} ${size}px ${FONT}`
  return size
}

export function drawWhoCard(canvas, result, sizeKey = 'story') {
  const { width, height } = CARD_SIZES[sizeKey] ?? CARD_SIZES.story
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  const { player, archetype, reasons, tags } = result
  const club = clubVisual(player.club)
  const story = height > 1500
  const pad = 84

  const bg = ctx.createLinearGradient(0, 0, width, height)
  bg.addColorStop(0, '#0a171d')
  bg.addColorStop(0.55, '#0f2a30')
  bg.addColorStop(1, '#071015')
  ctx.fillStyle = bg
  ctx.fillRect(0, 0, width, height)

  const glow = ctx.createRadialGradient(width * 0.82, height * 0.18, 20, width * 0.82, height * 0.18, width * 0.8)
  glow.addColorStop(0, `${club.color}88`)
  glow.addColorStop(1, 'rgba(10,23,29,0)')
  ctx.fillStyle = glow
  ctx.fillRect(0, 0, width, height)

  ctx.strokeStyle = 'rgba(70,226,181,0.10)'
  ctx.lineWidth = 6
  ctx.beginPath(); ctx.arc(width - 120, story ? 330 : 260, 300, 0, Math.PI * 2); ctx.stroke()
  ctx.beginPath(); ctx.arc(width - 120, story ? 330 : 260, 170, 0, Math.PI * 2); ctx.stroke()

  let y = story ? 150 : 110
  ctx.textBaseline = 'alphabetic'
  ctx.fillStyle = '#46e2b5'
  ctx.font = `800 40px ${FONT}`
  ctx.fillText('prismaXI', pad, y)
  ctx.fillStyle = '#8aa6ae'
  ctx.font = `700 26px ${FONT}`
  ctx.fillText('BẠN LÀ CẦU THỦ NÀO? · PREMIER LEAGUE 2026/27', pad, y + 48)

  y += story ? 150 : 110
  const avatar = story ? 130 : 100
  ctx.fillStyle = club.color
  ctx.beginPath(); ctx.arc(pad + avatar, y + avatar, avatar, 0, Math.PI * 2); ctx.fill()
  ctx.strokeStyle = 'rgba(255,255,255,0.85)'
  ctx.lineWidth = 8
  ctx.stroke()
  ctx.fillStyle = '#ffffff'
  ctx.textAlign = 'center'
  ctx.font = `800 ${Math.round(avatar * 0.72)}px ${FONT}`
  ctx.fillText(getInitials(player.name), pad + avatar, y + avatar + avatar * 0.25)
  ctx.textAlign = 'left'

  const badgeX = pad + avatar * 2 + 50
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `800 ${story ? 120 : 100}px ${FONT}`
  ctx.fillText(`#${player.shirtNumber ?? '–'}`, badgeX, y + avatar * 0.95)
  ctx.fillStyle = '#8aa6ae'
  ctx.font = `700 34px ${FONT}`
  ctx.fillText(`${club.code} · ${player.primaryPosition ?? ''}`, badgeX, y + avatar * 0.95 + 56)

  y += avatar * 2 + (story ? 90 : 60)
  ctx.fillStyle = '#8aa6ae'
  ctx.font = `700 40px ${FONT}`
  ctx.fillText('Bạn chính là', pad, y)
  y += story ? 110 : 96
  ctx.fillStyle = '#ffffff'
  const nameSize = fitFont(ctx, player.name, 800, story ? 112 : 96, 56, width - pad * 2)
  ctx.fillText(player.name, pad, y)
  y += Math.round(nameSize * 0.2) + 56
  ctx.fillStyle = '#c7dbd8'
  ctx.font = `600 36px ${FONT}`
  ctx.fillText(player.club, pad, y)

  y += story ? 90 : 70
  ctx.font = `800 40px ${FONT}`
  const titleWidth = ctx.measureText(archetype.title).width + 60
  ctx.fillStyle = '#46e2b5'
  roundRect(ctx, pad, y - 48, titleWidth, 72, 36); ctx.fill()
  ctx.fillStyle = '#05241c'
  ctx.fillText(archetype.title, pad + 30, y)

  y += story ? 90 : 76
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `500 ${story ? 40 : 36}px ${FONT}`
  const lineHeight = story ? 58 : 50
  const lines = wrapText(text => ctx.measureText(text).width, archetype.line, width - pad * 2, story ? 4 : 3)
  lines.forEach((line, index) => ctx.fillText(line, pad, y + index * lineHeight))
  y += lines.length * lineHeight + (story ? 40 : 24)

  const stats = [['OVR FC 27', player.fc27Overall], ['Bàn thắng', player.goals ?? 0], ['Kiến tạo', player.assists ?? 0]]
  const gap = 24
  const boxW = (width - pad * 2 - gap * 2) / 3
  const boxH = story ? 170 : 160
  stats.forEach(([label, value], index) => {
    const x = pad + index * (boxW + gap)
    ctx.fillStyle = 'rgba(255,255,255,0.06)'
    roundRect(ctx, x, y, boxW, boxH, 30); ctx.fill()
    ctx.strokeStyle = 'rgba(255,255,255,0.1)'; ctx.lineWidth = 2; ctx.stroke()
    ctx.fillStyle = index === 0 ? '#46e2b5' : '#ffffff'
    ctx.font = `800 ${story ? 84 : 72}px ${FONT}`
    ctx.fillText(String(value), x + 30, y + boxH * 0.58)
    ctx.fillStyle = '#8aa6ae'
    ctx.font = `600 28px ${FONT}`
    ctx.fillText(label, x + 30, y + boxH - 30)
  })
  y += boxH + (story ? 60 : 50)

  if (story && reasons.length) {
    ctx.fillStyle = '#8aa6ae'
    ctx.font = `700 30px ${FONT}`
    ctx.fillText('GIỐNG BẠN Ở CHỖ', pad, y)
    y += 56
    ctx.font = `600 36px ${FONT}`
    reasons.forEach(reason => {
      ctx.fillStyle = '#46e2b5'
      ctx.beginPath(); ctx.arc(pad + 12, y - 12, 9, 0, Math.PI * 2); ctx.fill()
      ctx.fillStyle = '#eaf5f2'
      ctx.fillText(reason, pad + 40, y)
      y += 54
    })
    y += 24
  }

  if (story && tags.length && y <= height - 200) {
    let x = pad
    ctx.font = `700 30px ${FONT}`
    tags.forEach(tag => {
      const w = ctx.measureText(tag).width + 44
      ctx.fillStyle = 'rgba(70,226,181,0.14)'
      roundRect(ctx, x, y - 40, w, 58, 29); ctx.fill()
      ctx.fillStyle = '#9af2cf'
      ctx.fillText(tag, x + 22, y)
      x += w + 16
    })
  }

  ctx.fillStyle = 'rgba(255,255,255,0.08)'
  ctx.fillRect(pad, height - 150, width - pad * 2, 2)
  ctx.fillStyle = '#eaf5f2'
  ctx.font = `700 34px ${FONT}`
  ctx.fillText('Còn bạn là ai? Thử ngay:', pad, height - 92)
  ctx.fillStyle = '#46e2b5'
  ctx.font = `800 36px ${FONT}`
  ctx.fillText('prismaxi.vercel.app', pad, height - 44)
  return canvas
}

export function cardFileName(player, sizeKey) {
  const slug = player.name.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '')
  return `prismaxi-ban-la-${slug || 'cau-thu'}-${CARD_SIZES[sizeKey]?.label.replace(':', 'x') ?? '9x16'}.png`
}
