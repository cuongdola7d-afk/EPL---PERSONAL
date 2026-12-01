import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import FlagIcon from './FlagIcon.jsx'
import {
  fetchWordleDictionary,
  fetchWordleStats,
  fetchWordleToday,
  revealWordleHint,
  submitWordleGuess,
} from '../api/wordle.js'
import {
  WORDLE_FLIP_TOTAL_MS,
  WORDLE_HINT_UNLOCK_TURNS,
  WORDLE_MAX_TURNS,
  buildRowWordGroups,
  buildShareText,
  createGuessSyncQueue,
  createTelexBurstQueue,
  createWordleDebugLog,
  decodeTelexBurst,
  decodeWordleKey,
  filterWordleSuggestions,
  formatWordleDateLabel,
  isWordleDebugEnabled,
  keyboardKeyStates,
  resolveWordleAccess,
  scoreWordleGuess,
  validateWordleGuessLocally,
  wordleFlipDelayMs,
  wordleToastMessage,
} from '../minigame/wordle.js'
import { clubVisual } from '../utils/matchView.js'
import { Countdown, ErrorBox, Loading, LoginGate, Sheet } from './MinigamePage.jsx'
import './WordleGame.css'

const KEYBOARD_ROWS = [
  ['Q', 'W', 'E', 'R', 'T', 'Y', 'U', 'I', 'O', 'P'],
  ['A', 'S', 'D', 'F', 'G', 'H', 'J', 'K', 'L'],
  ['Enter', 'Z', 'X', 'C', 'V', 'B', 'N', 'M', 'Backspace'],
]

async function copyToClipboard(text) {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text)
    return
  }
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.position = 'fixed'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  document.execCommand('copy')
  document.body.removeChild(area)
}

function WordleStatsBlock({ stats, highlightTurn = null }) {
  if (!stats) return <p className="mg-muted">Chưa có thống kê.</p>
  const dist = Array.isArray(stats.distribution) ? stats.distribution : [0, 0, 0, 0, 0, 0]
  const maxCount = Math.max(1, ...dist)
  return (
    <>
      <div className="wd-st">
        <div><b>{stats.played}</b><span>Đã chơi</span></div>
        <div><b>{stats.winPercentage}%</b><span>Thắng</span></div>
        <div><b>{stats.currentStreak}</b><span>Chuỗi</span></div>
        <div><b>{stats.maxStreak}</b><span>Dài nhất</span></div>
      </div>
      <div className="wd-dist" aria-label="Phân bố số lượt đoán">
        {dist.map((count, index) => {
          const turn = index + 1
          const widthPct = count > 0 ? Math.max(10, Math.round((count / maxCount) * 100)) : 0
          return (
            <div className="wd-dr" key={turn}>
              <span>{turn}</span>
              <div className="wd-bar-track">
                <i
                  className={highlightTurn === turn ? 'wd-me' : ''}
                  style={widthPct > 0 ? { width: `${widthPct}%` } : undefined}
                >
                  {count}
                </i>
              </div>
            </div>
          )
        })}
      </div>
    </>
  )
}

function WordleRulesSheet({ onClose }) {
  return (
    <Sheet title="Cách chơi" onClose={onClose}>
      <div className="wd-sheet-body">
        <p>Đoán <b>tên cầu thủ</b> Premier League 2026/27 trong 6 lượt. Mỗi lượt phải là tên của một cầu thủ có thật.</p>
        <div className="wd-ex" aria-hidden="true">
          <span className="wd-tile wd-hit">S</span>
          <span className="wd-tile wd-miss">A</span>
          <span className="wd-tile wd-near">L</span>
          <span className="wd-tile wd-miss">A</span>
          <span className="wd-tile wd-miss">H</span>
        </div>
        <ul>
          <li><b className="wd-c-hit">Xanh</b>: đúng chữ, đúng chỗ.</li>
          <li><b className="wd-c-near">Vàng</b>: có chữ này nhưng sai chỗ.</li>
          <li><b>Xám</b>: không có chữ này.</li>
          <li>Được đoán tên <b>từ 4 chữ cái tới đúng độ dài đáp án</b>. Tên ngắn hơn xếp từ ô đầu tiên bên trái, các ô thừa để trống. Muốn thắng phải đoán đúng tên đủ độ dài.</li>
          <li>Lưới chia ô theo đúng hình dạng của đáp án ngay từ đầu: đáp án 2 từ thì mọi hàng đều có khoảng trống giữa 2 từ. Tên bạn đoán được điền lần lượt vào các ô.</li>
          <li>Tên dùng <b>họ</b> của cầu thủ. Tên nhiều từ giữ nguyên các từ: MAC ALLISTER, VAN DIJK.</li>
          <li>Dấu và ký tự đặc biệt đổi thành chữ thường: Ødegaard → ODEGAARD, Muñoz → MUNOZ.</li>
          <li>Khi gõ, bên dưới hiện các tên cầu thủ khớp với chữ đã gõ. Bấm vào một tên để điền nhanh.</li>
          <li>Sau lượt 4 được mở 1 gợi ý: CLB của cầu thủ.</li>
          <li>Không tính điểm. Chỉ lưu thống kê của riêng bạn: số ván, % thắng, chuỗi ngày.</li>
        </ul>
        <div className="wd-sheet-acts">
          <button type="button" className="mg-primary" onClick={onClose}>Đã hiểu</button>
        </div>
      </div>
    </Sheet>
  )
}

function WordleStatsSheet({ accountId, initialStats, highlightTurn, onClose }) {
  const [state, setState] = useState({ stats: initialStats, loading: !initialStats, error: '' })

  useEffect(() => {
    if (!accountId) return undefined
    const controller = new AbortController()
    fetchWordleStats(accountId, controller.signal)
      .then(stats => {
        if (!controller.signal.aborted) setState({ stats, loading: false, error: '' })
      })
      .catch(failure => {
        if (!controller.signal.aborted && !initialStats) {
          setState({ stats: null, loading: false, error: failure.message })
        }
      })
    return () => controller.abort()
  }, [accountId, initialStats])

  return (
    <Sheet title="Thống kê của bạn" onClose={onClose}>
      <div className="wd-sheet-body">
        {state.loading ? <Loading /> : state.error ? <ErrorBox message={state.error} /> : (
          <WordleStatsBlock stats={state.stats} highlightTurn={highlightTurn} />
        )}
        <div className="wd-sheet-acts">
          <button type="button" className="mg-secondary" onClick={onClose}>Đóng</button>
        </div>
      </div>
    </Sheet>
  )
}

export default function WordleGame({ account, authLoading, authError, wordleInfo, onRetryInfo }) {
  const { routeAction } = resolveWordleAccess({ infoStatus: wordleInfo?.status ?? 'loading', account })
  const [data, setData] = useState(null)
  const [dictionary, setDictionary] = useState(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [hintBusy, setHintBusy] = useState(false)
  const [fallbackBusy, setFallbackBusy] = useState(false)
  const [pendingSyncCount, setPendingSyncCount] = useState(0)
  const [reloadTick, setReloadTick] = useState(0)

  const [input, setInput] = useState('')
  const [sugOpen, setSugOpen] = useState(false)
  const [shaking, setShaking] = useState(false)
  const [flipRow, setFlipRow] = useState(-1)
  const [toast, setToast] = useState({ message: '', open: false })
  const [sheet, setSheet] = useState(null)
  const [imeBannerOpen, setImeBannerOpen] = useState(false)
  const [debugEnabled, setDebugEnabled] = useState(() =>
    typeof window !== 'undefined'
      ? isWordleDebugEnabled(window.location.hash, window.location.search, window.localStorage)
      : false
  )

  const curRowRef = useRef(null)
  const imeInputRef = useRef(null)
  const rawRef = useRef('')
  const shadowRef = useRef('')
  const imeWarnedRef = useRef(false)
  const burstQueueRef = useRef(null)
  const syncQueueRef = useRef(null)
  const debugEnabledRef = useRef(debugEnabled)
  debugEnabledRef.current = debugEnabled
  const debugLogRef = useRef(null)
  if (!debugLogRef.current) debugLogRef.current = createWordleDebugLog()
  const dataRef = useRef(null)
  const finishedRef = useRef(false)
  const busyRef = useRef(false)
  const toastTimerRef = useRef(null)
  const shakeTimerRef = useRef(null)
  const flipTimerRef = useRef(null)

  const recordDebug = useCallback(entry => {
    if (!debugEnabledRef.current) return
    debugLogRef.current.push({
      t: Math.round(performance.now() * 10) / 10,
      ...entry,
    })
  }, [])

  useEffect(() => {
    const syncDebug = () => {
      setDebugEnabled(isWordleDebugEnabled(window.location.hash, window.location.search, window.localStorage))
    }
    window.addEventListener('hashchange', syncDebug)
    return () => window.removeEventListener('hashchange', syncDebug)
  }, [])

  const isCoarsePointer = () =>
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(pointer: coarse)').matches

  const syncHiddenInputSentinel = useCallback(() => {
    const el = imeInputRef.current
    if (!el) return
    el.value = ' '
    try { el.setSelectionRange(1, 1) } catch {}
  }, [])

  const resetShadow = useCallback(() => {
    burstQueueRef.current?.reset()
    shadowRef.current = ''
    syncHiddenInputSentinel()
  }, [syncHiddenInputSentinel])

  const focusDesktopInput = useCallback(() => {
    if (isCoarsePointer() || sheet || finishedRef.current || !dataRef.current) return
    const el = imeInputRef.current
    if (!el) return
    syncHiddenInputSentinel()
    if (document.activeElement !== el) {
      try { el.focus({ preventScroll: true }) } catch { el.focus() }
    }
  }, [sheet, syncHiddenInputSentinel])

  const setRawInput = useCallback((nextRaw, openSuggestions) => {
    rawRef.current = nextRaw
    setInput(nextRaw)
    if (openSuggestions !== undefined) setSugOpen(openSuggestions)
  }, [])

  const triggerImeWarning = useCallback(() => {
    if (imeWarnedRef.current) return
    imeWarnedRef.current = true
    setImeBannerOpen(true)
  }, [])

  const showToast = useCallback(message => {
    clearTimeout(toastTimerRef.current)
    setToast({ message, open: true })
    toastTimerRef.current = setTimeout(() => {
      setToast(prev => ({ ...prev, open: false }))
    }, 1800)
  }, [])

  const triggerShake = useCallback(() => {
    clearTimeout(shakeTimerRef.current)
    setShaking(false)
    requestAnimationFrame(() => {
      setShaking(true)
      shakeTimerRef.current = setTimeout(() => setShaking(false), 420)
    })
  }, [])

  useEffect(() => () => {
    clearTimeout(toastTimerRef.current)
    clearTimeout(shakeTimerRef.current)
    clearTimeout(flipTimerRef.current)
  }, [])

  useEffect(() => {
    if (routeAction === 'redirect') {
      window.location.hash = '#minigame'
    }
  }, [routeAction])

  useEffect(() => {
    if (routeAction !== 'play' || !account?.id) {
      setData(null)
      setDictionary(null)
      setLoading(false)
      setError('')
      setInput('')
      setSugOpen(false)
      return undefined
    }
    const controller = new AbortController()
    setLoading(true)
    setError('')

    Promise.all([
      fetchWordleToday(account.id, controller.signal),
      fetchWordleDictionary(account.id, controller.signal).catch(err => {
        if (err.status === 404 || err.name === 'AbortError') throw err
        return null
      }),
    ])
      .then(([todayData, dictData]) => {
        if (controller.signal.aborted) return
        setData(todayData)
        if (dictData) setDictionary(dictData)
        setLoading(false)
        setError('')
      })
      .catch(failure => {
        if (controller.signal.aborted) return
        if (failure.status === 404) {
          window.location.hash = '#minigame'
          return
        }
        setLoading(false)
        setError(failure.message)
      })

    return () => controller.abort()
  }, [account?.id, routeAction, reloadTick])

  const finished = !!data && data.status !== 'PLAYING'
  dataRef.current = data
  finishedRef.current = finished
  busyRef.current = fallbackBusy

  const dictionaryByLetters = useMemo(() => {
    if (!Array.isArray(dictionary)) return null
    const map = new Map()
    for (const entry of dictionary) {
      if (entry?.letters) map.set(entry.letters, entry)
    }
    return map
  }, [dictionary])

  // Background ordered sync queue for instant client-scored turns.
  useEffect(() => {
    if (!account?.id) {
      syncQueueRef.current?.cancel()
      syncQueueRef.current = null
      setPendingSyncCount(0)
      return undefined
    }
    const queue = createGuessSyncQueue({
      sendGuess: item => submitWordleGuess(account.id, item.letters, { date: item.date }),
      onSynced: (serverData, item) => {
        setData(prev => {
          if (!prev || prev.date !== serverData.date) return prev
          const mergedGuesses = prev.guesses.map(localGuess => {
            const fromServer = serverData.guesses[localGuess.turn - 1]
            return fromServer ?? localGuess
          })
          const fullyCaughtUp = mergedGuesses.length === serverData.guesses.length
          return {
            ...prev,
            key: serverData.key,
            serverTime: serverData.serverTime,
            hintUsed: serverData.hintUsed,
            hintClub: serverData.hintClub,
            guesses: mergedGuesses,
            status: fullyCaughtUp ? serverData.status : prev.status,
            answer: serverData.answer ?? prev.answer,
            stats: serverData.stats ?? prev.stats,
          }
        })
      },
      onMismatchOrRejected: async (_reason, failure) => {
        if (failure?.status === 404) {
          window.location.hash = '#minigame'
          return
        }
        try {
          const fresh = await fetchWordleToday(account.id)
          setData(fresh)
          resetShadow()
          setRawInput('', false)
          setFlipRow(-1)
          showToast('Đã đồng bộ lại ván chơi')
        } catch {
          setReloadTick(v => v + 1)
          showToast('Đã đồng bộ lại ván chơi')
        }
      },
      onPendingChange: count => setPendingSyncCount(count),
    })
    syncQueueRef.current = queue
    return () => {
      queue.cancel()
      if (syncQueueRef.current === queue) syncQueueRef.current = null
    }
  }, [account?.id, resetShadow, setRawInput, showToast])

  // Warn user before leaving page while client-scored turns are still syncing to server.
  useEffect(() => {
    if (pendingSyncCount <= 0) return undefined
    const handleBeforeUnload = event => {
      event.preventDefault()
      event.returnValue = ''
    }
    window.addEventListener('beforeunload', handleBeforeUnload)
    return () => window.removeEventListener('beforeunload', handleBeforeUnload)
  }, [pendingSyncCount])

  // Initialize Telex burst queue once and flush on unmount.
  useEffect(() => {
    burstQueueRef.current = createTelexBurstQueue({
      onFlush: burst => {
        const currentData = dataRef.current
        if (!currentData || finishedRef.current || busyRef.current) return
        const decoded = decodeTelexBurst(
          { raw: rawRef.current, shadow: shadowRef.current },
          burst,
          currentData.length
        )
        shadowRef.current = decoded.shadow
        rawRef.current = decoded.raw
        setInput(decoded.raw)
        setSugOpen(decoded.raw.length > 0)
        recordDebug({
          event: 'burst',
          deletes: burst.deletes,
          insert: burst.insert,
          raw: decoded.raw,
          shadow: decoded.shadow,
          uncertain: decoded.uncertain,
        })
        if (decoded.uncertain) triggerImeWarning()
        syncHiddenInputSentinel()
      },
    })
    return () => burstQueueRef.current?.reset()
  }, [recordDebug, syncHiddenInputSentinel, triggerImeWarning])

  // Keep desktop hidden input focused when playing (never focus on touch/mobile devices).
  useEffect(() => {
    if (routeAction === 'play' && data && !finished && !sheet) {
      focusDesktopInput()
    }
  }, [data, finished, focusDesktopInput, routeAction, sheet])

  const guessedLetters = useMemo(() => (data?.guesses ?? []).map(g => g.letters), [data?.guesses])
  const keyStates = useMemo(() => keyboardKeyStates(data?.guesses ?? []), [data?.guesses])
  const suggestions = useMemo(
    () => (data && sugOpen && input.length > 0 && dictionary
      ? filterWordleSuggestions(dictionary, input, guessedLetters, 5, data.length)
      : []),
    [data, dictionary, guessedLetters, input, sugOpen]
  )

  // Close floating suggestions when clicking outside the active row.
  useEffect(() => {
    if (!sugOpen) return undefined
    const handlePointerDown = event => {
      if (curRowRef.current && !curRowRef.current.contains(event.target)) {
        setSugOpen(false)
      }
    }
    document.addEventListener('pointerdown', handlePointerDown)
    return () => document.removeEventListener('pointerdown', handlePointerDown)
  }, [sugOpen])

  const handleMidnightRollover = useCallback(() => {
    syncQueueRef.current?.cancel()
    resetShadow()
    setRawInput('', false)
    setFlipRow(-1)
    setReloadTick(v => v + 1)
  }, [resetShadow, setRawInput])

  const submitCurrentGuess = useCallback(async () => {
    burstQueueRef.current?.flush()
    const currentData = dataRef.current
    const currentInput = rawRef.current
    if (!account?.id || !currentData || finishedRef.current || busyRef.current) return

    const decodedAnswer = decodeWordleKey(currentData.key)
    if (dictionaryByLetters && decodedAnswer && syncQueueRef.current) {
      const check = validateWordleGuessLocally({
        letters: currentInput,
        maxLength: currentData.length,
        dictionaryByLetters,
        guessedLetters: currentData.guesses.map(g => g.letters),
        finished: currentData.status !== 'PLAYING',
      })
      if (!check.ok) {
        showToast(wordleToastMessage(check.code, currentData.length))
        triggerShake()
        if (!isCoarsePointer()) requestAnimationFrame(() => focusDesktopInput())
        return
      }

      const { normalized, entry } = check
      const feedback = scoreWordleGuess(normalized, decodedAnswer)
      const turn = currentData.guesses.length + 1
      const nextStatus = normalized === decodedAnswer
        ? 'WON'
        : (turn >= WORDLE_MAX_TURNS ? 'LOST' : 'PLAYING')

      const optimisticGuess = {
        turn,
        word: entry.word,
        letters: normalized,
        feedback,
        playerName: entry.name,
        club: entry.club,
      }
      const nextData = {
        ...currentData,
        status: nextStatus,
        guesses: [...currentData.guesses, optimisticGuess],
      }
      dataRef.current = nextData
      finishedRef.current = nextStatus !== 'PLAYING'
      setData(nextData)
      resetShadow()
      setRawInput('', false)
      setFlipRow(turn - 1)
      clearTimeout(flipTimerRef.current)
      flipTimerRef.current = setTimeout(() => setFlipRow(-1), WORDLE_FLIP_TOTAL_MS + 40)

      syncQueueRef.current.enqueue({
        turn,
        letters: normalized,
        feedback,
        status: nextStatus,
        date: currentData.date,
      })

      if (nextStatus === 'PLAYING' && !isCoarsePointer()) {
        requestAnimationFrame(() => focusDesktopInput())
      }
      return
    }

    // Fallback path when dictionary failed to load: submit directly to server.
    setSugOpen(false)
    setFallbackBusy(true)
    try {
      const next = await submitWordleGuess(account.id, currentInput, { date: currentData.date })
      const submittedIndex = next.guesses.length - 1
      setData(prev => ({ ...next, stats: next.stats ?? prev?.stats ?? null }))
      resetShadow()
      setRawInput('', false)
      setFlipRow(submittedIndex)
      clearTimeout(flipTimerRef.current)
      flipTimerRef.current = setTimeout(() => setFlipRow(-1), WORDLE_FLIP_TOTAL_MS + 40)
    } catch (failure) {
      if (failure.status === 404) {
        window.location.hash = '#minigame'
        return
      }
      if (['TOO_SHORT', 'TOO_LONG', 'WRONG_LENGTH', 'NOT_A_PLAYER', 'ALREADY_GUESSED', 'INVALID_CHARACTERS'].includes(failure.code)) {
        showToast(wordleToastMessage(failure.code, currentData.length, failure.message))
        triggerShake()
      } else if (failure.code === 'GAME_FINISHED') {
        showToast(wordleToastMessage('GAME_FINISHED', currentData.length, failure.message))
        setReloadTick(v => v + 1)
      } else {
        showToast(failure.message)
      }
    } finally {
      setFallbackBusy(false)
      if (!isCoarsePointer()) requestAnimationFrame(() => focusDesktopInput())
    }
  }, [account?.id, dictionaryByLetters, focusDesktopInput, resetShadow, setRawInput, showToast, triggerShake])

  const handleVirtualKey = useCallback(key => {
    if (!dataRef.current || finishedRef.current || busyRef.current) return
    if (key === 'Enter') {
      submitCurrentGuess()
      return
    }
    burstQueueRef.current?.flush()
    resetShadow()
    if (key === 'Backspace') {
      const next = rawRef.current.slice(0, -1)
      setRawInput(next, next.length > 0)
      return
    }
    if (/^[A-Z]$/.test(key)) {
      if (rawRef.current.length >= dataRef.current.length) return
      setRawInput(rawRef.current + key, true)
    }
  }, [resetShadow, setRawInput, submitCurrentGuess])

  // Attach beforeinput/composition/input listeners to desktop hidden <input> so Unikey/EVKey Telex bursts are decoded.
  useEffect(() => {
    const el = imeInputRef.current
    if (!el || !data || finished || sheet) return undefined

    const eventIsComposingRef = { current: false }

    const onBeforeInput = event => {
      if (busyRef.current || finishedRef.current) {
        event.preventDefault()
        return
      }
      const { inputType, data: evData } = event
      recordDebug({ event: 'beforeinput', inputType, data: evData ?? null })
      if (inputType === 'deleteContentBackward') {
        event.preventDefault()
        burstQueueRef.current?.pushDelete(1)
        return
      }
      if ((inputType === 'insertText' || inputType === 'insertFromPaste') && evData) {
        event.preventDefault()
        burstQueueRef.current?.pushInsert(evData)
        return
      }
      if (inputType === 'insertCompositionText' && evData && !eventIsComposingRef.current) {
        event.preventDefault()
        burstQueueRef.current?.pushInsert(evData)
      }
    }

    const onCompStart = event => {
      eventIsComposingRef.current = true
      recordDebug({ event: 'compositionstart', data: event.data ?? null })
    }

    const onCompUpdate = event => {
      recordDebug({ event: 'compositionupdate', data: event.data ?? null })
    }

    const onCompEnd = event => {
      eventIsComposingRef.current = false
      recordDebug({ event: 'compositionend', data: event.data ?? null })
      if (busyRef.current || finishedRef.current) return
      if (event.data) {
        burstQueueRef.current?.pushInsert(event.data)
      }
      syncHiddenInputSentinel()
    }

    const onInputFallback = event => {
      recordDebug({ event: 'input', inputType: event.inputType ?? null, data: event.data ?? null })
      // Keep hidden input clean if an unusual IME bypassed cancelable beforeinput.
      if (el.value !== ' ' && !eventIsComposingRef.current) {
        syncHiddenInputSentinel()
      }
    }

    el.addEventListener('beforeinput', onBeforeInput)
    el.addEventListener('compositionstart', onCompStart)
    el.addEventListener('compositionupdate', onCompUpdate)
    el.addEventListener('compositionend', onCompEnd)
    el.addEventListener('input', onInputFallback)
    return () => {
      el.removeEventListener('beforeinput', onBeforeInput)
      el.removeEventListener('compositionstart', onCompStart)
      el.removeEventListener('compositionupdate', onCompUpdate)
      el.removeEventListener('compositionend', onCompEnd)
      el.removeEventListener('input', onInputFallback)
    }
  }, [data, finished, recordDebug, sheet, syncHiddenInputSentinel])

  // Global keydown on desktop: handles Enter, logs debug keydowns, or redirects focus to the hidden <input> if unfocused.
  useEffect(() => {
    const onKeyDown = event => {
      if (!data || finished || fallbackBusy || sheet) return
      if (event.ctrlKey || event.metaKey || event.altKey) return
      const target = event.target
      const isHiddenInput = target === imeInputRef.current
      if (!isHiddenInput) {
        const tag = target?.tagName
        if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target?.isContentEditable) return
      }
      recordDebug({ event: 'keydown', key: event.key, code: event.code, isComposing: Boolean(event.isComposing) })
      if (event.key === 'Enter' && !event.isComposing) {
        event.preventDefault()
        submitCurrentGuess()
        return
      }
      // If user typed while focus was outside the hidden input (e.g. after clicking card/button),
      // redirect desktop focus or process synthetic non-IME keydown events cleanly.
      if (!isHiddenInput && !isCoarsePointer()) {
        if (event.key === 'Backspace') {
          event.preventDefault()
          focusDesktopInput()
          handleVirtualKey('Backspace')
          return
        }
        if (event.key.length === 1 && /^[a-zA-Z]$/.test(event.key)) {
          event.preventDefault()
          focusDesktopInput()
          handleVirtualKey(event.key.toUpperCase())
        }
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [data, fallbackBusy, finished, focusDesktopInput, handleVirtualKey, recordDebug, sheet, submitCurrentGuess])

  const handleRevealHint = async () => {
    if (!account?.id || !data || finished || hintBusy || data.hintUsed || data.guesses.length < WORDLE_HINT_UNLOCK_TURNS) return
    setHintBusy(true)
    try {
      await syncQueueRef.current?.waitUntilIdle()
      const current = dataRef.current
      if (!current || current.status !== 'PLAYING' || current.hintUsed) return
      const next = await revealWordleHint(account.id, { date: current.date })
      setData(prev => {
        if (!prev || prev.date !== next.date) return prev
        return { ...prev, hintUsed: next.hintUsed, hintClub: next.hintClub, serverTime: next.serverTime }
      })
    } catch (failure) {
      if (failure.status === 404) {
        window.location.hash = '#minigame'
        return
      }
      showToast(wordleToastMessage(failure.code, data.length, failure.message))
    } finally {
      setHintBusy(false)
    }
  }

  const handleCopyDebugLog = async () => {
    try {
      await copyToClipboard(debugLogRef.current.toJson())
      showToast('Đã chép log chẩn đoán')
    } catch {
      showToast('Không thể sao chép log')
    }
  }

  const handleShare = async () => {
    if (!data || !finished) return
    const text = buildShareText({
      puzzleNumber: data.puzzleNumber,
      status: data.status,
      guesses: data.guesses,
      shape: data.shape,
    })
    try {
      await copyToClipboard(text)
      showToast('Đã chép kết quả')
    } catch {
      showToast('Không thể sao chép vào bộ nhớ tạm')
    }
  }

  const metaDate = data?.date ?? wordleInfo?.data?.date ?? null
  const dateLabel = metaDate ? formatWordleDateLabel(metaDate) : ''
  const countdownSource = data
    ? { serverTime: data.serverTime, nextDailyAt: data.nextAt }
    : wordleInfo?.data
      ? { serverTime: wordleInfo.data.serverTime, nextDailyAt: wordleInfo.data.nextAt }
      : null
  const puzzleNumber = data?.puzzleNumber ?? wordleInfo?.data?.puzzleNumber ?? null
  const currentTurn = data ? Math.min(WORDLE_MAX_TURNS, data.guesses.length + 1) : 1
  const hintUnlocked = !!data && data.guesses.length >= WORDLE_HINT_UNLOCK_TURNS && !finished
  const hintVisual = data?.hintClub ? clubVisual(data.hintClub) : null
  const answer = data?.answer ?? null
  const preliminaryAnswer = useMemo(() => {
    if (!finished || answer || !data?.key) return null
    const decoded = decodeWordleKey(data.key)
    if (!decoded) return null
    const entry = dictionaryByLetters?.get(decoded)
    return entry
      ? { name: entry.name, club: entry.club, word: entry.word }
      : { name: decoded, club: '', word: decoded }
  }, [answer, data?.key, dictionaryByLetters, finished])
  const answerVisual = answer ? clubVisual(answer.club) : (preliminaryAnswer?.club ? clubVisual(preliminaryAnswer.club) : null)
  const answerPrefix = answer
    ? [answer.club, answer.position].filter(Boolean).join(' · ')
    : ''
  const answerSuffix = answer && answer.age != null ? `${answer.age} tuổi` : ''

  if (routeAction === 'redirect') return null

  return (
    <div className="wd-game">
      <div className="mg-game-heading wd-heading">
        <a className="mg-back" href="#minigame">← Minigame</a>
        <div className="mg-heading-copy">
          <h1>{puzzleNumber != null ? `Wordle cầu thủ #${puzzleNumber}` : 'Wordle cầu thủ'}</h1>
          <span className="mg-mode-chip mg-daily-chip">
            Daily{dateLabel ? ` · ${dateLabel}` : ''} ·{' '}
            <span className="wd-clock-inline">
              ⏱ <Countdown source={countdownSource} onExpire={handleMidnightRollover} />
            </span>
          </span>
        </div>
        <div className="wd-head-actions">
          <button
            type="button"
            className="mg-icon-button wd-ib"
            aria-label="Cách chơi"
            title="Cách chơi"
            onClick={() => setSheet('rules')}
          >
            ?
          </button>
          <button
            type="button"
            className="mg-icon-button wd-ib"
            aria-label="Thống kê của bạn"
            title="Thống kê của bạn"
            disabled={!account}
            onClick={() => setSheet('stats')}
          >
            📊
          </button>
        </div>
      </div>

      {routeAction === 'loading' ? (
        <Loading />
      ) : routeAction === 'error' ? (
        <ErrorBox message={wordleInfo?.error || 'Không kiểm tra được trạng thái Wordle.'} onRetry={onRetryInfo} />
      ) : routeAction === 'login' ? (
        <LoginGate authLoading={authLoading} authError={authError} />
      ) : loading && !data ? (
        <Loading />
      ) : error && !data ? (
        <ErrorBox message={error} onRetry={() => setReloadTick(v => v + 1)} disabled={loading} />
      ) : data ? (
        <section
          className="wd-card"
          aria-label="Bảng chơi Wordle cầu thủ"
          onClick={event => {
            if (!event.target.closest('button, a')) focusDesktopInput()
          }}
        >
          <input
            ref={imeInputRef}
            type="text"
            className="wd-ime-input"
            tabIndex={-1}
            autoComplete="off"
            autoCorrect="off"
            autoCapitalize="off"
            spellCheck={false}
            aria-label="Nhập tên cầu thủ"
            onBlur={resetShadow}
          />
          <div className="wd-meta">
            <span className="wd-pill">
              {finished ? 'Đã xong' : <>Lượt <b>{currentTurn}</b>/{WORDLE_MAX_TURNS}</>}
            </span>
            {debugEnabled && (
              <button
                type="button"
                className="wd-debug-btn"
                onClick={handleCopyDebugLog}
              >
                📋 Sao chép log
              </button>
            )}
          </div>

          <div
            className="wd-board"
            style={{
              '--wd-len': data.length,
              '--wd-gaps': Math.max(0, (data.shape?.length ?? 1) - 1),
            }}
          >
            {Array.from({ length: WORDLE_MAX_TURNS }, (_, rowIndex) => {
              if (rowIndex < data.guesses.length) {
                const guess = data.guesses[rowIndex]
                const groups = buildRowWordGroups({
                  shape: data.shape,
                  letters: guess.letters,
                  feedback: guess.feedback,
                  length: data.length,
                })
                const shouldFlip = flipRow === rowIndex
                return (
                  <div className="wd-row" key={rowIndex}>
                    <div className="wd-tiles">
                      {groups.map((tiles, gIdx) => (
                        <div className="wd-word" key={gIdx}>
                          {tiles.map(tile => {
                            const animateFlip = shouldFlip && tile.state !== 'pad'
                            return (
                              <span
                                key={tile.index}
                                className={`wd-tile wd-${tile.state}${animateFlip ? ' wd-flip' : ''}`}
                                style={animateFlip ? { animationDelay: `${wordleFlipDelayMs(tile.index, guess.letters.length)}ms` } : undefined}
                              >
                                {tile.letter}
                              </span>
                            )
                          })}
                        </div>
                      ))}
                    </div>
                    <div className="wd-who">
                      <b>{guess.playerName}</b> · {guess.club}
                    </div>
                  </div>
                )
              }

              if (rowIndex === data.guesses.length && !finished) {
                const groups = buildRowWordGroups({
                  shape: data.shape,
                  letters: input,
                  length: data.length,
                })
                const showSug = sugOpen && input.length > 0 && dictionary !== null
                return (
                  <div
                    className={`wd-row wd-cur${shaking ? ' wd-shake' : ''}`}
                    ref={curRowRef}
                    key={rowIndex}
                  >
                    <div className="wd-tiles">
                      {groups.map((tiles, gIdx) => (
                        <div className="wd-word" key={gIdx}>
                          {tiles.map(tile => (
                            <span
                              key={tile.index}
                              className={`wd-tile${tile.state === 'filled' ? ' wd-f' : ''}`}
                            >
                              {tile.letter}
                            </span>
                          ))}
                        </div>
                      ))}
                    </div>
                    <div className="wd-who" aria-hidden="true" />
                    {showSug && (
                      <div className="wd-sug" role="listbox" aria-label="Gợi ý tên cầu thủ">
                        {suggestions.length > 0 ? (
                          suggestions.map(entry => (
                            <button
                              type="button"
                              role="option"
                              aria-selected="false"
                              key={entry.letters}
                              onClick={() => {
                                resetShadow()
                                setRawInput(entry.letters, false)
                                focusDesktopInput()
                              }}
                            >
                              <b>
                                <span className="wd-mt">{entry.matched}</span>
                                {entry.rest}
                              </b>
                              <small>{entry.name} · {entry.club}</small>
                            </button>
                          ))
                        ) : (
                          <span className="wd-none">
                            Không có cầu thủ nào (4–{data.length} chữ) bắt đầu bằng “{input}”
                          </span>
                        )}
                      </div>
                    )}
                  </div>
                )
              }

              const emptyGroups = buildRowWordGroups({
                shape: data.shape,
                letters: '',
                length: data.length,
              })
              return (
                <div className="wd-row" key={rowIndex}>
                  <div className="wd-tiles">
                    {emptyGroups.map((tiles, gIdx) => (
                      <div className="wd-word" key={gIdx}>
                        {tiles.map(tile => (
                          <span key={tile.index} className="wd-tile" />
                        ))}
                      </div>
                    ))}
                  </div>
                  <div className="wd-who" aria-hidden="true" />
                </div>
              )
            })}
          </div>

          {imeBannerOpen && (
            <div className="wd-ime" role="status">
              <b>⌨️ Phát hiện bộ gõ tiếng Việt</b>
              <span>
                Web đã tự đổi lại chữ cho bạn (Â → AA, Ị → IJ…). Nếu thấy sai chữ, bấm ⌫ để sửa, hoặc chuyển Unikey sang gõ tiếng Anh (<kbd>Ctrl</kbd>+<kbd>Shift</kbd> hoặc <kbd>Alt</kbd>+<kbd>Z</kbd>).
              </span>
              <button type="button" onClick={() => setImeBannerOpen(false)}>Đã hiểu</button>
            </div>
          )}

          <div className="wd-hint">
            {data.hintUsed && data.hintClub ? (
              <span className="wd-hint-got">
                <span className="wd-crest" style={{ background: hintVisual.color }}>
                  {hintVisual.code}
                </span>
                Cầu thủ của {data.hintClub}
              </span>
            ) : (
              <button
                type="button"
                disabled={!hintUnlocked || hintBusy}
                onClick={handleRevealHint}
              >
                💡 Gợi ý: xem CLB{data.guesses.length >= WORDLE_HINT_UNLOCK_TURNS ? '' : ' · mở sau lượt 4'}
              </button>
            )}
          </div>

          <div className="wd-kb" role="group" aria-label="Bàn phím ảo">
            {KEYBOARD_ROWS.map((row, rIdx) => (
              <div className="wd-kr" key={rIdx}>
                {row.map(key => {
                  const isWide = key === 'Enter' || key === 'Backspace'
                  const label = key === 'Enter' ? 'ĐOÁN' : key === 'Backspace' ? '⌫' : key
                  const state = !isWide ? keyStates[key] : ''
                  return (
                    <button
                      type="button"
                      key={key}
                      className={`wd-k${isWide ? ' wd-wide' : ''}${state ? ` wd-${state}` : ''}`}
                      disabled={finished || fallbackBusy}
                      aria-label={key === 'Enter' ? 'Đoán' : key === 'Backspace' ? 'Xóa chữ' : key}
                      onClick={() => handleVirtualKey(key)}
                    >
                      {label}
                    </button>
                  )
                })}
              </div>
            ))}
          </div>

          {finished && (answer || preliminaryAnswer) && (
            <div className="wd-res" aria-live="polite">
              <div className="wd-rh">
                <span className="wd-rh-ico" aria-hidden="true">{data.status === 'WON' ? '🎉' : '😢'}</span>
                <div>
                  <span className={`wd-ok${data.status === 'WON' ? '' : ' wd-lose'}`}>
                    {data.status === 'WON' ? `Chính xác! ${data.guesses.length}/${WORDLE_MAX_TURNS}` : 'Hết lượt'}
                  </span>
                  <small>
                    {data.status === 'WON' ? `Bạn đoán ra sau ${data.guesses.length} lượt` : 'Đáp án hôm nay là'}
                  </small>
                </div>
              </div>

              {answer ? (
                <div className="wd-pc">
                  <span className="wd-no" style={{ background: answerVisual.color }}>
                    {answer.shirtNumber ?? '—'}
                  </span>
                  <div className="wd-pc-copy">
                    <b>{answer.name}</b>
                    <small className="flag-inline">
                      {answerPrefix && <span>{answerPrefix}</span>}
                      {answerPrefix && answer.nationality && <span aria-hidden="true">·</span>}
                      {answer.nationality && (
                        <>
                          <FlagIcon nationality={answer.nationality} size="sm" />
                          <span>{answer.nationality}</span>
                        </>
                      )}
                      {(answerPrefix || answer.nationality) && answerSuffix && <span aria-hidden="true">·</span>}
                      {answerSuffix && <span>{answerSuffix}</span>}
                    </small>
                  </div>
                  {answer.overall != null && (
                    <span className="wd-ovr" title="OVR FC 27">{answer.overall}</span>
                  )}
                </div>
              ) : (
                <div className="wd-pc wd-pc-pending" aria-busy="true">
                  <span className="wd-no wd-skel" aria-hidden="true" />
                  <div className="wd-pc-copy">
                    <b>{preliminaryAnswer.name}</b>
                    <small>
                      {preliminaryAnswer.club ? `${preliminaryAnswer.club} · ` : ''}
                      <span className="wd-skel wd-skel-inline" aria-hidden="true" />
                    </small>
                  </div>
                  <span className="wd-ovr wd-skel" aria-hidden="true" />
                </div>
              )}

              {answer ? (
                <WordleStatsBlock
                  stats={data.stats}
                  highlightTurn={data.status === 'WON' ? data.guesses.length : null}
                />
              ) : (
                <div className="wd-stats-skel" aria-busy="true" aria-label="Đang tải thống kê">
                  <div className="wd-st">
                    {[0, 1, 2, 3].map(i => (
                      <div key={i}><span className="wd-skel wd-skel-num" /></div>
                    ))}
                  </div>
                  <div className="wd-dist">
                    {[0, 1, 2, 3, 4, 5].map(i => (
                      <div className="wd-dr" key={i}>
                        <span>{i + 1}</span>
                        <div className="wd-bar-track"><span className="wd-skel wd-skel-bar" /></div>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              <div className="wd-acts">
                <button type="button" className="wd-share-btn" onClick={handleShare}>
                  Chia sẻ kết quả
                </button>
              </div>
            </div>
          )}
        </section>
      ) : null}

      <div className={`wd-toast${toast.open ? ' wd-on' : ''}`} role="status" aria-live="polite">
        {toast.message}
      </div>

      {sheet === 'rules' && <WordleRulesSheet onClose={() => setSheet(null)} />}
      {sheet === 'stats' && account && (
        <WordleStatsSheet
          accountId={account.id}
          initialStats={data?.stats ?? null}
          highlightTurn={data?.status === 'WON' ? data.guesses.length : null}
          onClose={() => setSheet(null)}
        />
      )}
    </div>
  )
}
