import { useEffect, useRef, useState } from 'react'
import type { ScoreRankSection } from '../types'
import { IconClose, IconMinus, IconPlus } from './Icons'

/** 中等展示宽度上限：1200px 宽的分段表铺满 1480 的框太大，820 差不多刚好一屏看两屏高 */
const COMFORT_W = 820

interface Props {
  open: boolean
  /** 按公告类别分好的段，每段里是该类别的分段表截图 */
  sections: ScoreRankSection[]
  /** 同一批图拼成的 PDF（带类别页），只给「导出 PDF」用 */
  pdfUrl: string | null
  title: string
  onClose: () => void
}

/**
 * 本站自己的公告阅读器。
 *
 * <p>公告正文本来就是一张张分段表截图，所以这里直接铺图，不再用 canvas 重画一遍。
 * 排法与官网一致：先一条类别标题（理工农医类 / 非理工农医类 / 英语类 / 艺体类 /
 * 退役大学生士兵），接着是这一类下面那几张表，整体竖着连续滚动、滚到哪儿加载哪儿；
 * 横向不给滚动条，放大后按住拖动看左右。
 *
 * <p>图片屏蔽右键菜单、拖拽和选中，防止随手另存。
 * 刻意不做「点遮罩关闭」和「Esc 关闭」，退出只有右上角那个叉一条路（用户明确要求）。
 */
export default function NoticeReader({ open, sections, pdfUrl, title, onClose }: Props) {
  const [zoom, setZoom] = useState(1)
  const [stageW, setStageW] = useState(0)
  const [panX, setPanX] = useState(0)
  const [grabbing, setGrabbing] = useState(false)
  const [exporting, setExporting] = useState(false)
  const stageRef = useRef<HTMLDivElement>(null)
  const dragRef = useRef<{ x: number; pan: number } | null>(null)

  // 前后端分域部署时 <a download> 的 download 属性跨域不生效（会变成直接打开），
  // 所以这里自己 fetch 成 blob 再存盘；拿不到就退化成新标签页打开
  async function downloadPdf() {
    if (!pdfUrl || exporting) return
    setExporting(true)
    try {
      const res = await fetch(pdfUrl)
      if (!res.ok) throw new Error(`HTTP ${res.status}`)
      const blob = await res.blob()
      const href = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = href
      a.download = `${title}.pdf`
      document.body.appendChild(a)
      a.click()
      a.remove()
      window.setTimeout(() => URL.revokeObjectURL(href), 4000)
    } catch {
      window.open(pdfUrl, '_blank', 'noopener')
    } finally {
      setExporting(false)
    }
  }

  const all = sections.flatMap((s) => s.images)  // 公告图 770 / 1200 两种宽度，铺满整个框会把一屏占死，看着又糙又糊；
  // 基准宽取「原图宽」和「中等展示宽 820」里的小者，居中摆，想看清再按放大
  const nativeW = all.length ? Math.max(...all.map((i) => i.w)) : 0
  const baseW = stageW ? Math.min(stageW, nativeW || stageW, COMFORT_W) : 0
  const imgW = Math.round(baseW * zoom)
  const canPan = imgW > stageW + 1
  const clamp = (v: number) => Math.min(0, Math.max(stageW - imgW, v))

  // 打开期间锁住页面滚动，关掉再放开；顺便把缩放和拖动位置复位
  useEffect(() => {
    if (!open) return
    const prev = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    setZoom(1)
    setPanX(0)
    return () => {
      document.body.style.overflow = prev
    }
  }, [open])

  // 量舞台宽度，窗口变了重量（适应宽度就按这个算）
  useEffect(() => {
    if (!open) return
    const measure = () => {
      const stage = stageRef.current
      if (!stage) return
      const style = getComputedStyle(stage)
      const pad = parseFloat(style.paddingLeft) + parseFloat(style.paddingRight)
      setStageW(Math.max(240, stage.clientWidth - pad))
    }
    measure()
    window.addEventListener('resize', measure)
    return () => window.removeEventListener('resize', measure)
  }, [open])

  // 缩放后把拖动位置重新夹回可视范围，别让图飞出屏幕
  useEffect(() => {
    setPanX((prev) => Math.min(0, Math.max(stageW - imgW, prev)))
  }, [stageW, imgW])

  const zoomBy = (delta: number) => {
    setZoom((prev) => Math.min(2.5, Math.max(1, Number((prev + delta).toFixed(2)))))
  }

  const onDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!canPan) return
    dragRef.current = { x: e.clientX, pan: panX }
    setGrabbing(true)
  }

  const onMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = dragRef.current
    if (!d) return
    setPanX(clamp(d.pan + (e.clientX - d.x)))
  }

  const onUp = () => {
    dragRef.current = null
    setGrabbing(false)
  }

  if (!open) return null

  return (
    <div className="pdfx" role="dialog" aria-modal="true" aria-label={title}>
      <div className="pdfx__box">
        <header className="pdfx__head">
          <h2 className="pdfx__title" title={title}>
            {title}
          </h2>
          <button type="button" className="pdfx__close" onClick={onClose} aria-label="关闭" title="关闭">
            <IconClose size={18} />
          </button>
        </header>

        <div className="pdfx__bar">
          <div className="pdfx__group pdfx__group--end">
            <button
              type="button"
              className="pdfx__btn"
              onClick={() => zoomBy(-0.25)}
              disabled={zoom <= 1}
              aria-label="缩小"
            >
              <IconMinus size={14} />
            </button>
            <button
              type="button"
              className="pdfx__btn pdfx__btn--fit"
              onClick={() => setZoom(1)}
              disabled={zoom === 1}
            >
              适应宽度
            </button>
            <button
              type="button"
              className="pdfx__btn"
              onClick={() => zoomBy(0.25)}
              disabled={zoom >= 2.5}
              aria-label="放大"
            >
              <IconPlus size={14} />
            </button>
            {pdfUrl ? (
              <button
                type="button"
                className="pdfx__btn pdfx__btn--export"
                onClick={downloadPdf}
                disabled={exporting}
              >
                {exporting ? '导出中…' : '导出 PDF'}
              </button>
            ) : null}
          </div>
        </div>

        <div
          ref={stageRef}
          className={`pdfx__stage ${canPan ? 'is-pannable' : ''} ${grabbing ? 'is-grabbing' : ''}`}
          onPointerDown={onDown}
          onPointerMove={onMove}
          onPointerUp={onUp}
          onPointerLeave={onUp}
          onPointerCancel={onUp}
          onContextMenu={(e) => e.preventDefault()}
        >
          {all.length ? (
            <div className="viewer__track" style={{ width: imgW, transform: `translateX(${panX}px)` }}>
              {sections.map((sec, si) => (
                <div key={sec.label} className="viewer__sec">
                  <div className="viewer__cap">
                    <span className="viewer__cap-title" title={sec.title}>
                      {sec.title}
                    </span>
                    <span className="viewer__cap-batch">招生类型：{sec.batch}</span>
                  </div>
                  {sec.images.map((img) => (
                    <div
                      key={img.url}
                      className="viewer__shot"
                      style={{ aspectRatio: `${img.w} / ${img.h}` }}
                    >
                      <img
                        src={img.url}
                        alt={`${sec.label}分段表`}
                        loading={si === 0 ? 'eager' : 'lazy'}
                        decoding="async"
                        draggable={false}
                      />
                      <span className="viewer__shield" aria-hidden="true" />
                    </div>
                  ))}
                </div>
              ))}
            </div>
          ) : (
            <div className="pdfx__hint">这次没取到公告里的分段表，回去打开官方公告看吧。</div>
          )}
        </div>
      </div>
    </div>
  )
}
