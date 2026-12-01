import test from 'node:test'
import assert from 'node:assert/strict'
import {
  buildGridShareText,
  buildGridToast,
  clearGridInfoCache,
  filterGridSuggestions,
  formatGridDateLabel,
  formatGridDayMonth,
  gridHubSummary,
  gridPopupTitle,
  readGridInfoCache,
  resolveGridHubState,
  shortClubName,
  writeGridInfoCache,
} from './grid.js'
import { parseMinigameRoute } from './playerGuess.js'

const SAMPLE_PLAYERS = [
  { id: 1, name: 'Martin Ødegaard', club: 'Arsenal FC', shirtNumber: 8, nationality: 'Norway', fc27Overall: 88 },
  { id: 2, name: 'Bukayo Saka', club: 'Arsenal FC', shirtNumber: 7, nationality: 'England', fc27Overall: 88 },
  { id: 3, name: 'Emiliano Martínez', club: 'Aston Villa FC', shirtNumber: 23, nationality: 'Argentina', fc27Overall: 87 },
  { id: 4, name: 'Gabriel Martinelli', club: 'Arsenal FC', shirtNumber: 11, nationality: 'Brazil', fc27Overall: 83 },
  { id: 5, name: 'Lisandro Martínez', club: 'Manchester United FC', shirtNumber: 6, nationality: 'Argentina', fc27Overall: 84 },
  { id: 6, name: 'Daniel Muñoz', club: 'Crystal Palace FC', shirtNumber: 12, nationality: 'Colombia', fc27Overall: 80 },
  { id: 7, name: 'Martín Zubimendi', club: 'Arsenal FC', shirtNumber: 36, nationality: 'Spain', fc27Overall: 84 },
  { id: 8, name: 'Anthony Martial', club: 'Fulham FC', shirtNumber: 9, nationality: 'France', fc27Overall: 76 },
  { id: 9, name: 'Martin Dúbravka', club: 'Tottenham Hotspur FC', shirtNumber: 39, nationality: 'Slovakia', fc27Overall: 75 },
]

test('parseMinigameRoute recognizes #minigame/grid', () => {
  assert.deepEqual(parseMinigameRoute('#minigame/grid'), { game: 'GRID', mode: null })
  assert.deepEqual(parseMinigameRoute('#minigame/grid?debug=1'), { game: 'GRID', mode: null })
})

test('filterGridSuggestions matches accent-insensitively, caps at 6, and sorts used players last', () => {
  assert.deepEqual(filterGridSuggestions(SAMPLE_PLAYERS, 'm', new Set()), [])

  // Query "marti" matches 7 players in SAMPLE_PLAYERS; cap at 6, and put used player #3 at the bottom
  const used = new Set([3, 7])
  const results = filterGridSuggestions(SAMPLE_PLAYERS, 'Marti', used, 6)
  assert.equal(results.length, 6)

  // 5 unused + 2 used match "Marti"; slicing to 6 keeps all 5 unused first and 1 used at the bottom
  const unusedPart = results.filter(p => !p.used)
  const usedPart = results.filter(p => p.used)
  assert.equal(unusedPart.length, 5)
  assert.equal(usedPart.length, 1)
  assert.deepEqual(
    results.map(p => p.used),
    [false, false, false, false, false, true]
  )

  // Accent-insensitive search for "munoz"
  const munoz = filterGridSuggestions(SAMPLE_PLAYERS, 'munoz', new Set())
  assert.equal(munoz.length, 1)
  assert.equal(munoz[0].id, 6)
})

test('buildGridToast produces exact copy for correct and all 4 error reasons', () => {
  const rows = [
    { id: 1, name: 'Arsenal FC', code: 'ARS' },
    { id: 2, name: 'Liverpool FC', code: 'LIV' },
    { id: 3, name: 'Chelsea FC', code: 'CHE' },
  ]
  const cols = [
    { type: 'COUNTRY', code: 'England', label: 'Anh' },
    { type: 'COUNTRY', code: 'France', label: 'Pháp' },
    { type: 'REGION', code: 'SOUTH_AMERICA', label: 'Nam Mỹ' },
  ]

  const ok = buildGridToast({
    result: { correct: true, cellIndex: 0, rarityPct: 12 },
    player: { id: 2, name: 'Bukayo Saka', nationality: 'England' },
    rows,
    cols,
  })
  assert.equal(ok.ok, true)
  assert.equal(ok.text, 'Chính xác! Bukayo Saka vào ô Arsenal × Anh · 12% người chơi cũng chọn')

  const notInClubs = buildGridToast({
    result: { correct: false, reason: 'NOT_IN_CLUBS' },
    player: { id: 99, name: 'Erling Haaland', nationality: 'Norway' },
    rows,
    cols,
  })
  assert.equal(notInClubs.ok, false)
  assert.equal(notInClubs.text, 'Sai: Erling Haaland không đá cho CLB nào trong lưới')

  const natMismatch = buildGridToast({
    result: { correct: false, reason: 'NATIONALITY_MISMATCH' },
    player: { id: 1, name: 'Martin Ødegaard', nationality: 'Norway' },
    rows,
    cols,
  })
  assert.equal(natMismatch.ok, false)
  assert.equal(natMismatch.reason, 'NATIONALITY_MISMATCH')
  assert.equal(natMismatch.nationality, 'Norway')
  assert.equal(natMismatch.natLabel, 'Na Uy')
  assert.equal(natMismatch.text, 'Sai: Martin Ødegaard là người Na Uy, không khớp cột nào')

  const taken = buildGridToast({
    result: { correct: false, reason: 'CELL_TAKEN', cellIndex: 0 },
    player: { id: 10, name: 'Declan Rice', nationality: 'England' },
    rows,
    cols,
    existingCell: { name: 'Bukayo Saka' },
  })
  assert.equal(taken.ok, false)
  assert.equal(taken.text, 'Ô Arsenal × Anh đã có Bukayo Saka')

  const alreadyUsed = buildGridToast({
    result: { correct: false, reason: 'ALREADY_USED' },
    player: { id: 2, name: 'Bukayo Saka', nationality: 'England' },
    rows,
    cols,
  })
  assert.equal(alreadyUsed.ok, false)
  assert.equal(alreadyUsed.text, 'Bukayo Saka đã được dùng rồi')
})

test('gridPopupTitle handles all 3 completion states', () => {
  assert.equal(gridPopupTitle({ status: 'COMPLETED', wrongCount: 0 }), 'Hoàn hảo! 🎯')
  assert.equal(gridPopupTitle({ status: 'COMPLETED', wrongCount: 2 }), 'Hoàn thành lưới! 🎉')
  assert.equal(gridPopupTitle({ status: 'GAVE_UP', wrongCount: 0 }), 'Kết thúc ván')
})

test('buildGridShareText formats emojis (<15% gold, >=15% green, empty black) and link', () => {
  const share = buildGridShareText({
    puzzleNumber: 7,
    wrongCount: 1,
    rarityScore: 284,
    filledCells: [
      { cellIndex: 0, rarityPct: 40 },
      { cellIndex: 1, rarityPct: 14 }, // rare (< 15) -> yellow
      { cellIndex: 2, rarityPct: 15 }, // >= 15 -> green
      { cellIndex: 3, rarityPct: 20 },
      { cellIndex: 4, rarityPct: 30 },
      { cellIndex: 5, rarityPct: 50 },
      { cellIndex: 6, rarityPct: 10 }, // rare -> yellow
      { cellIndex: 7, rarityPct: 25 },
      // cellIndex 8 missing -> black
    ],
  })
  assert.equal(
    share,
    [
      'prismaXI · Lưới cầu thủ #7',
      '8/9 · sai 1 · độ hiếm 284',
      '🟩🟨🟩',
      '🟩🟩🟩',
      '🟨🟩⬛',
      'https://prismaxi.vercel.app/#minigame/grid',
    ].join('\n')
  )
})

test('cache helpers and hub summary work cleanly', () => {
  const mem = new Map()
  const storage = {
    getItem: k => (mem.has(k) ? mem.get(k) : null),
    setItem: (k, v) => mem.set(k, v),
    removeItem: k => mem.delete(k),
  }

  assert.equal(readGridInfoCache(storage), null)
  writeGridInfoCache({ enabled: true, puzzleNumber: 3, date: '2026-12-01' }, storage)
  assert.deepEqual(readGridInfoCache(storage), { enabled: true, puzzleNumber: 3, date: '2026-12-01' })

  assert.equal(resolveGridHubState({ infoStatus: 'disabled', cachedInfo: readGridInfoCache(storage), infoData: null }).mode, 'hidden')
  assert.equal(resolveGridHubState({ infoStatus: 'loading', cachedInfo: readGridInfoCache(storage), infoData: null }).mode, 'card')

  clearGridInfoCache(storage)
  assert.equal(readGridInfoCache(storage), null)
  assert.equal(resolveGridHubState({ infoStatus: 'loading', cachedInfo: null, infoData: null }).mode, 'skeleton')

  assert.equal(shortClubName('Tottenham Hotspur FC'), 'Tottenham')
  assert.equal(formatGridDateLabel('2026-12-01'), 'Thứ Ba 01/12')
  assert.equal(formatGridDayMonth('2026-12-01'), '01/12')

  const sumDone = gridHubSummary({ id: 1 }, { loading: false, data: { puzzleNumber: 3, status: 'COMPLETED', rarityScore: 210, filledCells: new Array(9) } }, null)
  assert.equal(sumDone.statusDone, true)
  assert.equal(sumDone.statusText, 'Hoàn thành 9/9 · độ hiếm 210')
})
