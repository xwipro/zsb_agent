import { useEffect, useRef } from 'react'
import type { KeyboardEvent } from 'react'
import { IconSend } from './Icons'

interface Props {
  value: string
  disabled?: boolean
  ctrlEnter: boolean
  onChange: (v: string) => void
  onSend: () => void
  onQuickSend: (text: string) => void
}

const SUGGESTIONS = [
  '专升本考哪些科目？',
  '报名需要什么条件？',
  '什么时候报名和考试？',
  '毕业证和普通本科一样吗？',
]

export default function Composer({
  value,
  disabled,
  ctrlEnter,
  onChange,
  onSend,
  onQuickSend,
}: Props) {
  const ref = useRef<HTMLTextAreaElement>(null)

  useEffect(() => {
    const el = ref.current
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(Math.max(el.scrollHeight, 80), 240)}px`
  }, [value])

  function handleKeyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    if (e.key !== 'Enter') return
    if (e.nativeEvent.isComposing) return
    const wantSend = ctrlEnter ? e.ctrlKey || e.metaKey : !e.shiftKey
    if (!wantSend) return
    e.preventDefault()
    if (!disabled && value.trim()) onSend()
  }

  return (
    <div className="composer-wrap">
      <div className="suggestions">
        {SUGGESTIONS.map((s) => (
          <button
            key={s}
            type="button"
            className="suggestion"
            disabled={disabled}
            onClick={() => onQuickSend(s)}
          >
            {s}
          </button>
        ))}
      </div>

      <div className="composer">
        <textarea
          ref={ref}
          value={value}
          rows={1}
          placeholder="请说出您对专升本存在的疑惑"
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={handleKeyDown}
        />
        <button
          type="button"
          className="send-btn"
          onClick={onSend}
          disabled={disabled || !value.trim()}
          aria-label="发送"
        >
          <IconSend size={18} />
        </button>
      </div>

      <p className="composer-note">AI 分析仅供参考，分数线以省教育考试院公布为准</p>
    </div>
  )
}
