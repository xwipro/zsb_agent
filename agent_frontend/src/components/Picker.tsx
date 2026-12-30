import { useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import type { CSSProperties } from 'react'
import { IconCheck, IconChevron } from './Icons'

export interface PickerOption {
  value: string
  label: string
  hint?: string
}

interface PickerProps {
  ariaLabel: string
  placeholder?: string
  value?: string
  options: PickerOption[]
  onSelect: (value: string) => void
}

/**
 * 可搜索的只读选择框：可以直接打字筛选，但最终只能从数据库列表里选，不接受自由文本。
 * 面板挂在 body 上，避免被聊天滚动容器裁切。
 */
export default function Picker({ ariaLabel, placeholder = '请选择', value = '', options, onSelect }: PickerProps) {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [panelStyle, setPanelStyle] = useState<CSSProperties>({})
  const input = useRef<HTMLInputElement>(null)
  const panel = useRef<HTMLDivElement>(null)

  const current = options.find((o) => o.value === value)

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    if (!q || q === (current?.label ?? '').toLowerCase()) return options
    return options.filter((o) => o.label.toLowerCase().includes(q))
  }, [options, query, current])

  function openPanel() {
    const rect = input.current?.getBoundingClientRect()
    if (!rect) return
    const vh = window.innerHeight
    const room = vh - rect.bottom - 16
    if (room < 200 && rect.top > room) {
      setPanelStyle({
        top: 'auto',
        bottom: vh - rect.top + 6,
        left: rect.left,
        width: rect.width,
        maxHeight: Math.min(272, rect.top - 16),
      })
    } else {
      setPanelStyle({ top: rect.bottom + 6, left: rect.left, width: rect.width, maxHeight: Math.min(272, room) })
    }
    setQuery(current?.label ?? '')
    setOpen(true)
    requestAnimationFrame(() => input.current?.select())
  }

  function closePanel() {
    setOpen(false)
    setQuery('')
  }

  function pick(next: PickerOption) {
    closePanel()
    onSelect(next.value)
  }

  useEffect(() => {
    if (!open) return
    const onDown = (e: MouseEvent) => {
      const target = e.target as Node
      if (input.current?.contains(target) || panel.current?.contains(target)) return
      closePanel()
    }
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') closePanel()
    }
    // 页面滚动时关闭（面板自身滚动不算）
    const onScroll = (e: Event) => {
      if (panel.current && e.target instanceof Node && panel.current.contains(e.target)) return
      closePanel()
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    window.addEventListener('resize', closePanel)
    window.addEventListener('scroll', onScroll, true)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
      window.removeEventListener('resize', closePanel)
      window.removeEventListener('scroll', onScroll, true)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  return (
    <>
      <div className="picker">
        <input
          ref={input}
          className="picker__input"
          value={open ? query : (current?.label ?? '')}
          placeholder={placeholder}
          role="combobox"
          aria-label={ariaLabel}
          aria-expanded={open}
          aria-autocomplete="list"
          autoComplete="off"
          onFocus={openPanel}
          onClick={() => {
            if (!open) openPanel()
          }}
          onChange={(e) => {
            const next = e.target.value
            if (!open) openPanel()
            setQuery(next)
          }}
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              e.preventDefault()
              if (open && filtered.length) pick(filtered[0])
              else if (!open) openPanel()
            }
          }}
        />
        <IconChevron size={15} className={`picker__chev${open ? ' is-open' : ''}`} />
      </div>

      {open &&
        createPortal(
          <div className="picker__panel" role="listbox" aria-label={ariaLabel} ref={panel} style={panelStyle}>
            {filtered.length === 0 && <p className="picker__empty">没有匹配的选项</p>}
            {filtered.map((o) => (
              <button
                key={o.value}
                type="button"
                role="option"
                aria-selected={o.value === value}
                className={`picker__item${o.value === value ? ' is-active' : ''}`}
                onMouseDown={(e) => e.preventDefault()}
                onClick={() => pick(o)}
              >
                <span className="picker__item-label">{o.label}</span>
                {o.hint && <span className="picker__item-hint">{o.hint}</span>}
                {o.value === value && <IconCheck size={14} className="picker__tick" />}
              </button>
            ))}
          </div>,
          document.body,
        )}
    </>
  )
}
