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
import { CARD_SIZES, SHIRT_CLIP, cardFileName, drawWhoCard, jerseyInk, jerseyName, loadCardFonts, playerSubtitle } from '../minigame/whoCard.js'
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

function Jersey({ color, name, number, blank = false }) {
  const scale = Math.min(1, 9 / Math.max(name.length, 1))
  return <div className={`who-jersey${blank ? ' who-jersey-blank' : ''}`}
    style={{ clipPath: SHIRT_CLIP, background: color, '--who-ink': blank ? undefined : jerseyInk(color), '--who-name-scale': scale }}>
    <span className="who-jersey-name">{name}</span>
    <span className="who-jersey-number">{number}</span>
  </div>
}

function PitchLines() {
  return <svg className="who-pitch" aria-hidden="true" viewBox="0 0 400 400" fill="none" stroke="currentColor" strokeWidth="2">
    <circle cx="200" cy="200" r="90" /><line x1="0" y1="200" x2="400" y2="200" /><circle cx="200" cy="200" r="4" fill="currentColor" />
  </svg>
}

function Intro({ onStart, loading }) {
  return <section className="who-intro">
    <div className="who-shirt-panel">
      <PitchLines />
      <Jersey blank color="var(--who-blank)" name="TÊN BẠN" number="?" />
    </div>
    <div className="who-intro-copy">
      <h1>Bạn là cầu thủ nào?</h1>
      <p>Trả lời 8 câu về cách bạn đá phủi, nhận về một cầu thủ Premier League thật của mùa này và chiếc áo in tên họ.</p>
      <div className="who-chips"><span>Khoảng 1 phút</span><span>Không cần đăng nhập</span><span>Có ảnh để khoe</span></div>
      <button className="who-cta" onClick={onStart}>Bắt đầu</button>
      {loading && <p className="who-small">Đang tải danh sách cầu thủ trong lúc bạn trả lời…</p>}
    </div>
  </section>
}

function Question({ index, answers, onAnswer, onBack }) {
  const question = QUESTIONS[index]
  const total = QUESTIONS.length
  const headingRef = useRef(null)
  useEffect(() => { headingRef.current?.focus() }, [index])
  const left = total - index - 1
  return <section className="who-question" aria-labelledby="who-q-title">
    <div className="who-progress" role="progressbar" aria-label="Tiến độ" aria-valuemin={1} aria-valuemax={total} aria-valuenow={index + 1}>
      {QUESTIONS.map((item, itemIndex) => <span key={item.title} className={itemIndex <= index ? 'who-done' : ''} />)}
    </div>
    <div className="who-question-body">
      <div className="who-question-head">
        <p className="who-step" aria-hidden="true">{index + 1}<span>/{total}</span></p>
        <h2 id="who-q-title" ref={headingRef} tabIndex={-1}><span className="who-sr">Câu {index + 1} trên {total}. </span>{question.title}</h2>
        <p className="who-small">Chọn theo phản xạ đầu tiên, không có đáp án sai.</p>
      </div>
      <div className="who-options">
        {question.options.map((option, optionIndex) => <button key={option.label} type="button"
          className={`who-option${answers[index] === optionIndex ? ' who-picked' : ''}`} onClick={() => onAnswer(optionIndex)}>
          <span className="who-option-key" aria-hidden="true">{String.fromCharCode(65 + optionIndex)}</span>
          <span className="who-option-text">{option.label}</span>
        </button>)}
      </div>
    </div>
    <div className="who-question-foot">
      {index > 0 ? <button type="button" className="who-back-step" onClick={onBack}>Quay lại câu {index}</button> : <span />}
      <span className="who-small">{left > 0 ? `Còn ${left} câu, chưa tới một phút` : 'Câu cuối rồi, chọn xong là có kết quả'}</span>
    </div>
  </section>
}

function ResultView({ result, code, own }) {
  const { player, archetype, reasons, tags, facts } = result
  const club = clubVisual(player.club)
  const [busy, setBusy] = useState('')
  const [note, setNote] = useState('')
  const shareLink = `${WHO_SHARE_URL}/r/${code}`
  const number = player.shirtNumber != null ? String(player.shirtNumber) : ''

  useEffect(() => { loadCardFonts() }, [])

  async function makeBlob(sizeKey) {
    await loadCardFonts()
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
    const text = `Mình đá phủi giống ${player.name} (${archetype.title}) trên prismaXI. Còn bạn là cầu thủ nào?`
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
    <section className="who-shirt-panel who-result-shirt" aria-label={`Áo đấu của ${player.name}`}>
      <PitchLines />
      <p className="who-shirt-caption">{own ? 'Áo của bạn đã in xong' : 'Áo đã in xong'}</p>
      <Jersey color={club.color} name={jerseyName(player.name)} number={number} />
      <p className="who-shirt-sub">{playerSubtitle(player)}</p>
    </section>

    <section className="who-detail" aria-label={`Kết quả: ${player.name}`}>
      <div className="who-identity">
        <p className="who-kicker">{own ? 'Bạn chính là' : 'Người chơi này là'}</p>
        <h1>{player.name}</h1>
        <p className="who-identity-sub">{playerSubtitle(player)}</p>
        <span className="who-archetype">{archetype.title}</span>
      </div>
      <p className="who-line">{archetype.line}</p>

      <div className="who-stats">
        <div><b className="who-accent">{player.fc27Overall ?? '–'}</b><span>Chỉ số FC 27</span></div>
        <div><b>{player.goals ?? 0}</b><span>Bàn thắng<span className="who-wide"> mùa này</span></span></div>
        <div><b>{player.assists ?? 0}</b><span>Kiến tạo<span className="who-wide"> mùa này</span></span></div>
      </div>

      <div className="who-why">
        {(reasons.length > 0 || tags.length > 0) && <div>
          <h2>Giống {own ? 'bạn' : 'người chơi'} ở chỗ</h2>
          {reasons.length > 0 && <ul>{reasons.map(reason => <li key={reason}>{reason}</li>)}</ul>}
          {tags.length > 0 && <div className="who-chips who-tags">{tags.map(tag => <span key={tag}>{tag}</span>)}</div>}
        </div>}
        {facts?.length > 0 && <div>
          <h2>Hồ sơ cầu thủ</h2>
          <div className="who-chips">{facts.map(fact => <span key={fact}>{fact}</span>)}</div>
        </div>}
      </div>

      <div className="who-actions">
        {own ? <>
          <div className="who-buttons">
            <button className="who-cta" disabled={!!busy} onClick={share}>{busy === 'share' ? 'Đang tạo ảnh…' : 'Chia sẻ kết quả'}</button>
            <button className="who-ghost" disabled={!!busy} onClick={() => download('story')}>{busy === 'story' ? 'Đang tạo…' :
              <><span className="who-wide">Tải ảnh dọc cho TikTok</span><span className="who-narrow">Ảnh dọc TikTok</span></>}</button>
            <button className="who-ghost" disabled={!!busy} onClick={() => download('feed')}>{busy === 'feed' ? 'Đang tạo…' :
              <><span className="who-wide">Tải ảnh vuông cho feed</span><span className="who-narrow">Ảnh vuông feed</span></>}</button>
          </div>
          <p className="who-small who-note" role="status">{note}</p>
        </> : <div className="who-invite">
          <h2>Còn bạn là cầu thủ nào?</h2>
          <p className="who-small">8 câu hỏi, chưa tới một phút, không cần đăng nhập.</p>
          <div className="who-buttons"><a className="who-cta" href={WHO_HASH}>Chơi ngay</a></div>
        </div>}
        <div className="who-links">
          {own && <a href={WHO_HASH}>Làm lại từ đầu</a>}
          <a href={playerDetailHash(player.id, WHO_SEASON, `${WHO_HASH}/r/${code}`)}>Xem hồ sơ {player.name}</a>
          <a href="#minigame/wordle">Thử Wordle cầu thủ hôm nay</a>
          <a href="#fantasy">Lập đội Fantasy vòng tới</a>
        </div>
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
