import { useEffect, useMemo, useRef, useState } from 'react'
import { fetchPlayers } from '../api/players.js'
import {
  QUESTIONS,
  WHO_HASH,
  WHO_SEASON,
  WHO_SHARE_URL,
  decodeAnswers,
  encodeAnswers,
  pickResult,
  whoResultHash,
} from '../minigame/whoAreYou.js'
import { CARD_SIZES, cardFileName, drawWhoCard } from '../minigame/whoCard.js'
import { getInitials } from '../utils/initials.js'
import { clubVisual } from '../utils/matchView.js'
import { playerDetailHash } from '../utils/playerRoute.js'
import './WhoAreYouGame.css'

const OWN_RESULT_KEY = 'prismaxi-who-own'

function readOwnCode() {
  try { return window.sessionStorage.getItem(OWN_RESULT_KEY) } catch { return null }
}
function writeOwnCode(code) {
  try { window.sessionStorage.setItem(OWN_RESULT_KEY, code) } catch { /* trình duyệt chặn lưu thì thôi */ }
}

function canvasToBlob(canvas) {
  return new Promise((resolve, reject) => {
    canvas.toBlob(blob => (blob ? resolve(blob) : reject(new Error('Không tạo được ảnh.'))), 'image/png')
  })
}

function Intro({ onStart, loading }) {
  return <section className="who-intro mg-panel">
    <p className="mg-eyebrow">PRISMAXI / BẠN LÀ AI</p>
    <h1>Bạn là cầu thủ nào?</h1>
    <p>8 câu hỏi, không cần đăng nhập. Trả lời thật lòng, prismaXI sẽ soi dữ liệu Premier League 2026/27 và tìm cầu thủ giống bạn nhất.</p>
    <ul className="who-intro-points">
      <li>Ghép theo vị trí, lối chơi, chân thuận, vóc dáng và phong độ mùa này</li>
      <li>Nhận thẻ kết quả để tải về hoặc chia sẻ cho hội bạn</li>
    </ul>
    <button className="mg-primary" onClick={onStart}>Bắt đầu <span aria-hidden="true">→</span></button>
    {loading && <p className="mg-muted who-intro-note">Đang tải danh sách cầu thủ trong lúc bạn trả lời…</p>}
  </section>
}

function Question({ index, answers, onAnswer, onBack }) {
  const question = QUESTIONS[index]
  const headingRef = useRef(null)
  useEffect(() => { headingRef.current?.focus() }, [index])
  return <section className="who-question mg-panel" aria-labelledby="who-q-title">
    <div className="who-progress" aria-hidden="true"><span style={{ width: `${((index + 1) / QUESTIONS.length) * 100}%` }} /></div>
    <p className="who-step">Câu {index + 1}/{QUESTIONS.length}</p>
    <h2 id="who-q-title" ref={headingRef} tabIndex={-1}>{question.title}</h2>
    <div className="who-options">
      {question.options.map((option, optionIndex) => <button key={option.label} type="button"
        className={`who-option${answers[index] === optionIndex ? ' who-picked' : ''}`} onClick={() => onAnswer(optionIndex)}>
        <span className="who-option-key" aria-hidden="true">{String.fromCharCode(65 + optionIndex)}</span>
        <span>{option.label}</span>
      </button>)}
    </div>
    {index > 0 && <button type="button" className="who-back-step" onClick={onBack}>← Câu trước</button>}
  </section>
}

function ResultView({ result, code, own }) {
  const { player, archetype, reasons, tags, runnersUp } = result
  const club = clubVisual(player.club)
  const [busy, setBusy] = useState('')
  const [note, setNote] = useState('')
  const shareLink = `${WHO_SHARE_URL}/r/${code}`

  async function makeBlob(sizeKey) {
    const canvas = document.createElement('canvas')
    drawWhoCard(canvas, result, sizeKey)
    return canvasToBlob(canvas)
  }

  async function download(sizeKey) {
    setBusy(sizeKey); setNote('')
    try {
      const blob = await makeBlob(sizeKey)
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = cardFileName(player, sizeKey)
      document.body.appendChild(link)
      link.click()
      link.remove()
      setTimeout(() => URL.revokeObjectURL(url), 4000)
      setNote(`Đã tạo ảnh ${CARD_SIZES[sizeKey].label}.`)
    } catch (failure) {
      setNote(failure.message || 'Không tạo được ảnh.')
    } finally {
      setBusy('')
    }
  }

  async function share() {
    setBusy('share'); setNote('')
    const text = `Mình là ${player.name} (${archetype.title}) trên prismaXI. Còn bạn là ai?`
    try {
      const blob = await makeBlob('story')
      const file = typeof File === 'function' ? new File([blob], cardFileName(player, 'story'), { type: 'image/png' }) : null
      if (file && navigator.canShare?.({ files: [file] })) {
        await navigator.share({ files: [file], text, url: shareLink })
      } else if (navigator.share) {
        await navigator.share({ text, url: shareLink })
      } else {
        await navigator.clipboard.writeText(`${text} ${shareLink}`)
        setNote('Đã chép link kết quả, dán vào đâu cũng được.')
      }
    } catch (failure) {
      if (failure?.name !== 'AbortError') {
        try {
          await navigator.clipboard.writeText(`${text} ${shareLink}`)
          setNote('Đã chép link kết quả, dán vào đâu cũng được.')
        } catch {
          setNote(`Không chia sẻ được. Link của bạn: ${shareLink}`)
        }
      }
    } finally {
      setBusy('')
    }
  }

  return <div className="who-result">
    <section className="who-card" style={{ '--who-club': club.color }} aria-label={`Kết quả: ${player.name}`}>
      <p className="who-card-kicker">{own ? 'Bạn chính là' : 'Người chơi này là'}</p>
      <div className="who-card-head">
        <span className="who-card-avatar" aria-hidden="true">{getInitials(player.name)}</span>
        <div className="who-card-id">
          <h1>{player.name}</h1>
          <span>{player.club} · {player.primaryPosition ?? player.position} · #{player.shirtNumber ?? '–'}</span>
        </div>
      </div>
      <span className="who-card-title">{archetype.title}</span>
      <p className="who-card-line">{archetype.line}</p>
      <div className="who-card-stats">
        <div><b className="who-accent">{player.fc27Overall}</b><span>OVR FC 27</span></div>
        <div><b>{player.goals ?? 0}</b><span>Bàn thắng</span></div>
        <div><b>{player.assists ?? 0}</b><span>Kiến tạo</span></div>
      </div>
      {reasons.length > 0 && <div className="who-card-reasons"><h2>Giống {own ? 'bạn' : 'người chơi'} ở chỗ</h2>
        <ul>{reasons.map(reason => <li key={reason}>{reason}</li>)}</ul></div>}
      {tags.length > 0 && <div className="who-tags">{tags.map(tag => <span key={tag}>{tag}</span>)}</div>}
      {runnersUp.length > 0 && <p className="who-runners">Suýt nữa thì là: {runnersUp.map(item => item.name).join(', ')}</p>}
    </section>

    <section className="who-actions mg-panel">
      {own ? <>
        <h2>Khoe với hội bạn</h2>
        <div className="who-buttons">
          <button className="mg-primary" disabled={!!busy} onClick={share}>{busy === 'share' ? 'Đang tạo ảnh…' : 'Chia sẻ kết quả'}</button>
          <button className="mg-secondary" disabled={!!busy} onClick={() => download('story')}>{busy === 'story' ? 'Đang tạo…' : 'Tải ảnh 9:16'}</button>
          <button className="mg-secondary" disabled={!!busy} onClick={() => download('feed')}>{busy === 'feed' ? 'Đang tạo…' : 'Tải ảnh 4:5'}</button>
        </div>
        <p className="mg-muted who-note" role="status">{note}</p>
        <a className="who-replay" href={WHO_HASH}>Làm lại từ đầu</a>
      </> : <>
        <h2>Còn bạn là cầu thủ nào?</h2>
        <p className="mg-muted">8 câu hỏi, chưa tới một phút, không cần đăng nhập.</p>
        <div className="who-buttons"><a className="mg-primary" href={WHO_HASH}>Chơi ngay <span aria-hidden="true">→</span></a></div>
      </>}
      <div className="who-next">
        <a href={playerDetailHash(player.id, WHO_SEASON, `${WHO_HASH}/r/${code}`)}>Xem hồ sơ {player.name} <span aria-hidden="true">→</span></a>
        <a href="#minigame/wordle">Thử Wordle cầu thủ hôm nay <span aria-hidden="true">→</span></a>
        <a href="#fantasy">Lập đội Fantasy vòng tới <span aria-hidden="true">→</span></a>
      </div>
    </section>
  </div>
}

export default function WhoAreYouGame({ route }) {
  const routeAnswers = useMemo(() => decodeAnswers(route?.code ?? ''), [route?.code])
  const [players, setPlayers] = useState({ status: 'loading', list: [], error: '' })
  const [reload, setReload] = useState(0)
  const [started, setStarted] = useState(false)
  const [step, setStep] = useState(0)
  const [answers, setAnswers] = useState([])

  useEffect(() => {
    const controller = new AbortController()
    setPlayers(previous => ({ ...previous, status: 'loading', error: '' }))
    fetchPlayers({}, controller.signal, WHO_SEASON)
      .then(list => { if (!controller.signal.aborted) setPlayers({ status: 'ready', list, error: '' }) })
      .catch(failure => {
        if (!controller.signal.aborted) setPlayers({ status: 'error', list: [], error: failure.message || 'Không tải được danh sách cầu thủ.' })
      })
    return () => controller.abort()
  }, [reload])

  useEffect(() => {
    if (!routeAnswers) { setStarted(false); setStep(0); setAnswers([]) }
  }, [routeAnswers])

  const result = useMemo(() => (routeAnswers && players.status === 'ready' ? pickResult(players.list, routeAnswers) : null),
    [routeAnswers, players])

  function answer(optionIndex) {
    const next = [...answers.slice(0, step), optionIndex]
    setAnswers(next)
    if (step + 1 < QUESTIONS.length) { setStep(step + 1); return }
    const code = encodeAnswers(next)
    writeOwnCode(code)
    window.location.hash = whoResultHash(next)
  }

  const heading = <div className="mg-game-heading"><a className="mg-back" href="#minigame">← Minigame</a>
    <div className="mg-heading-copy"><span className="mg-mode-chip">Bạn là cầu thủ nào · Chơi tự do</span></div></div>

  if (routeAnswers) {
    const code = encodeAnswers(routeAnswers)
    return <div className="who-page">{heading}
      {players.status === 'loading' ? <div className="mg-panel who-wait" role="status"><div className="who-spinner" aria-hidden="true" /><p>Đang soi dữ liệu để tìm cầu thủ giống bạn…</p></div> :
        players.status === 'error' ? <div className="mg-error" role="alert"><p>{players.error}</p><button className="mg-secondary" onClick={() => setReload(value => value + 1)}>Thử lại</button></div> :
          result ? <ResultView result={result} code={code} own={readOwnCode() === code} /> :
            <div className="mg-panel mg-empty"><h2>Chưa ghép được cầu thủ</h2><p>Dữ liệu cầu thủ đang trống. Bạn thử lại sau ít phút nhé.</p><a className="mg-primary" href={WHO_HASH}>Làm lại</a></div>}
    </div>
  }

  return <div className="who-page">{heading}
    {route?.code === null && window.location.hash.startsWith(`${WHO_HASH}/r/`) && <div className="mg-error" role="alert"><p>Link kết quả này không hợp lệ. Bạn chơi lại từ đầu nhé.</p></div>}
    {started ? <Question index={step} answers={answers} onAnswer={answer} onBack={() => setStep(value => Math.max(0, value - 1))} /> :
      <Intro loading={players.status === 'loading'} onStart={() => setStarted(true)} />}
    {players.status === 'error' && <div className="mg-error" role="alert"><p>{players.error}</p><button className="mg-secondary" onClick={() => setReload(value => value + 1)}>Tải lại</button></div>}
  </div>
}
