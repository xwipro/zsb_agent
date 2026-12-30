import { useEffect } from 'react'

interface Props {
  open: boolean
  title: string
  description: string
  confirmText?: string
  cancelText?: string
  tone?: 'danger' | 'primary'
  onConfirm: () => void
  onCancel: () => void
}

/** 通用二次确认：删除、注销这类不可撤销的操作都先过这一层 */
export default function ConfirmDialog({
  open,
  title,
  description,
  confirmText = '确认删除',
  cancelText = '取消',
  tone = 'danger',
  onConfirm,
  onCancel,
}: Props) {
  useEffect(() => {
    if (!open) return
    function onKey(e: KeyboardEvent) {
      // 只让 Esc 取消；回车不确认，避免误触把东西删掉
      if (e.key === 'Escape') onCancel()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [open, onCancel])

  if (!open) return null

  return (
    <div className="confirm" role="presentation" onMouseDown={onCancel}>
      <div
        className="confirm__box"
        role="alertdialog"
        aria-modal="true"
        aria-label={title}
        onMouseDown={(e) => e.stopPropagation()}
      >
        <h4>{title}</h4>
        <p>{description}</p>
        <div className="confirm__actions">
          <button type="button" className="btn btn--ghost btn--sm" onClick={onCancel}>
            {cancelText}
          </button>
          <button
            type="button"
            className={`btn ${tone === 'danger' ? 'btn--danger' : 'btn--primary'} btn--sm`}
            onClick={onConfirm}
          >
            {confirmText}
          </button>
        </div>
      </div>
    </div>
  )
}
