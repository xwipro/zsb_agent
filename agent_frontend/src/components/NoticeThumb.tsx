import { useEffect, useRef, useState } from 'react'
import type { ScoreRankImage } from '../types'

interface Props {
  images: ScoreRankImage[]
  /** 预览窗口高度，超出的部分裁掉并渐隐，让人一看就知道后面还有 */
  height?: number
}

/**
 * 卡片里的预览：直接铺公告里的那张原图（不重画、不转 canvas），
 * 按「一页纸」的样子摆在灰底上，只露上半截，底部渐隐。
 * 图禁止右键菜单/拖拽/选中，避免被随手另存。
 */
export default function NoticeThumb({ images, height = 320 }: Props) {
  const first = images[0]
  const imgRef = useRef<HTMLImageElement>(null)
  const [state, setState] = useState<'idle' | 'ok' | 'bad'>('idle')

  /**
   * 换图才重置状态，而且重置时先看 img 自己的 complete：
   * 图命中缓存时 load 事件可能在 useEffect 之前就跑完了，只写 onLoad 会永远停在「正在加载」。
   */
  useEffect(() => {
    const img = imgRef.current
    if (!img) {
      setState('idle')
      return
    }
    if (!img.complete) {
      setState('idle')
      return
    }
    setState(img.naturalWidth > 0 ? 'ok' : 'bad')
  }, [first?.url])

  if (!first) return null

  return (
    <div
      className="pdft"
      style={{ height }}
      onContextMenu={(e) => e.preventDefault()}
      onDragStart={(e) => e.preventDefault()}
    >
      {state !== 'ok' && (
        <div className="pdft__hint">
          {state === 'bad' ? '这张图没加载出来，点「查看全部」再试一次' : '正在加载官方分段表…'}
        </div>
      )}

      <div className={`pdft__sheet ${state === 'ok' ? '' : 'is-hidden'}`}>
        <img
          ref={imgRef}
          className="pdft__img"
          src={first.url}
          width={first.w}
          height={first.h}
          alt="成绩分段统计表"
          draggable={false}
          decoding="async"
          onLoad={() => setState('ok')}
          onError={() => setState('bad')}
        />
      </div>

      {state === 'ok' && <span className="pdft__fade" aria-hidden="true" />}
    </div>
  )
}
