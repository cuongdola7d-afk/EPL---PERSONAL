import { useEffect, useId, useRef } from 'react'
import { usePush } from './PushProvider.jsx'
import { clubVisual } from '../utils/matchView.js'
import { isAppleMobile } from '../utils/fanSave.js'

/** Native modal dialog: Esc and a click on the backdrop close it; focus goes back to whatever opened it. */
function Modal({ onClose, trigger, className, labelledBy, children }) {
  const ref = useRef(null)
  const close = useRef(onClose)
  close.current = onClose
  useEffect(() => {
    const dialog = ref.current
    if (!dialog.open) dialog.showModal()
    const closed = () => close.current()
    dialog.addEventListener('close', closed)
    return () => {
      dialog.removeEventListener('close', closed)
      // Removing the element closes the modal. A cleanup while it is still in the page (StrictMode re-run) must not
      // close it: the queued close event would reach the re-attached listener and shut the sheet at once.
      if (!dialog.isConnected && trigger?.isConnected) trigger.focus()
    }
  }, [trigger])
  return <dialog ref={ref} className={`push-dialog ${className}`} aria-labelledby={labelledBy}
    onClick={event => { if (event.target === ref.current) ref.current.close() }}>
    <div className="push-sheet">{children}</div>
  </dialog>
}

export function Crest({ name }) {
  const { color, code } = clubVisual(name ?? '')
  return <span className="push-crest" style={{ background: color }} aria-hidden="true">{code}</span>
}

export function SwitchRow({ on, label, busy, onToggle, children }) {
  return <button type="button" className="push-opt" role="switch" aria-checked={on} aria-busy={busy} aria-label={label}
    onClick={event => { if (!busy) onToggle(event.currentTarget) }}>
    {children}<span className="push-switch" aria-hidden="true" />
  </button>
}

function helpContent(kind) {
  const apple = isAppleMobile({ userAgent: navigator.userAgent, platform: navigator.platform, maxTouchPoints: navigator.maxTouchPoints })
  switch (kind) {
    case 'in-app':
      return [`Mở bằng ${apple ? 'Safari' : 'Chrome'} để nhận thông báo`,
        [`Bấm ${apple ? '•••' : '⋮'} ở góc trên`, 'Chọn Mở bằng trình duyệt']]
    case 'ios-install':
      return ['Bật thông báo trên iPhone',
        ['Mở web bằng Safari', 'Bấm nút Chia sẻ', 'Chọn Thêm vào MH chính', 'Mở prismaXI từ biểu tượng mới']]
    case 'ios-version':
      return ['Cần iOS 16.4 trở lên', []]
    case 'denied':
      return ['Thông báo đang bị chặn', apple
        ? ['Mở Cài đặt của iPhone', 'Chọn Thông báo, rồi prismaXI', 'Bật Cho phép thông báo']
        : ['Bấm biểu tượng cạnh địa chỉ web', 'Mở Thông báo, chọn Cho phép']]
    default:
      return ['Trình duyệt này không hỗ trợ thông báo', []]
  }
}

function HelpSheet({ kind, titleId, done }) {
  const [title, steps] = helpContent(kind)
  return <>
    <h2 id={titleId}>{title}</h2>
    {steps.length > 0 && <ol className="push-steps">{steps.map(step => <li key={step}>{step}</li>)}</ol>}
    <button type="button" className="push-primary" onClick={done}>Đã hiểu</button>
  </>
}

export default function PushDialogs({ dialog, confirm, onCloseDialog, onCloseConfirm }) {
  const push = usePush()
  const titleId = useId()
  const confirmId = useId()
  return <>
    {dialog && <Modal key={dialog.kind + (dialog.help ?? '')} className="push-bottom" onClose={onCloseDialog}
      trigger={dialog.trigger} labelledBy={titleId}>
      <div className="push-sheet-body">
        <HelpSheet kind={dialog.help} titleId={titleId} done={onCloseDialog} />
      </div>
    </Modal>}
    {confirm && <Modal className="push-confirm" onClose={onCloseConfirm} trigger={confirm.trigger} labelledBy={confirmId}>
      <h2 id={confirmId}>Bỏ theo dõi {confirm.name}?</h2>
      <div className="push-two">
        <button type="button" className="push-quiet" onClick={onCloseConfirm}>Giữ lại</button>
        <button type="button" className="push-primary" onClick={() => { push.unfollow(confirm.id); onCloseConfirm() }}>Bỏ theo dõi</button>
      </div>
    </Modal>}
  </>
}
