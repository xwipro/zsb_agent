import { useState } from 'react'
import type { RankCard } from '../types'
import { IconExternal } from './Icons'
import NoticeThumb from './NoticeThumb'
import NoticeReader from './NoticeReader'

/** 后端给的是 2026-04-27（旧数据可能是 Date.toString），统一说成人话 */
function cnDate(raw?: string | null): string {
  if (!raw) return ''
  const m = raw.match(/(\d{4})-(\d{1,2})-(\d{1,2})/)
  if (m) return `${m[1]}年${Number(m[2])}月${Number(m[3])}日`
  const d = new Date(raw)
  if (!Number.isNaN(d.getTime())) return `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日`
  return raw
}

/**
 * 聊天里的一分一档卡片。
 *
 * <p>左上角是公告标题（年份已经在标题里，不再单独贴「2026 年」标签），
 * 下面直接铺公告里的第一张原图，只露上半截、底部渐隐；想看全点「查看全部」进本站阅读器，
 * 阅读器里才按官网那套「理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵」分段。
 */
export default function ScoreRankCard({ rank }: { rank: RankCard }) {
  const [open, setOpen] = useState(false)
  const sections = rank.sections ?? []
  const images = sections[0]?.images ?? []
  const ready = rank.pdfState === 'ready' && images.length > 0
  const title = rank.title || `${rank.province}${rank.year ?? ''} 一分一档`
  const published = cnDate(rank.published)

  const hint =
    rank.pdfState === 'loading' || rank.pdfState === 'idle'
      ? '正在加载官方分段表…'
      : rank.pdfState === 'missing'
        ? rank.note || '这份分段表没取下来，可以直接打开官方公告查看。'
        : rank.authority
          ? `来源：${rank.authority}`
          : '来源：官方公告'

  return (
    <div className="rankcard">
      <div className="rankcard__head">
        <h3 className="rankcard__title" title={title}>
          {title}
        </h3>
        <div className="rank__tags">
          {published ? <span className="rank__tag">{published}发布</span> : null}
          {rank.noticeUrl ? (
            <a className="rank__link" href={rank.noticeUrl} target="_blank" rel="noreferrer">
              官方公告
              <IconExternal size={12} />
            </a>
          ) : null}
        </div>
      </div>

      <div className="rankcard__preview">
        {ready ? (
          <NoticeThumb images={images} height={320} />
        ) : (
          <div className="rankcard__pending">{hint}</div>
        )}
      </div>

      <div className="rankcard__foot">
        <p className="rank__note">{ready ? hint : ''}</p>
        {ready ? (
          <button type="button" className="rank__more" onClick={() => setOpen(true)} title="查看全部截图">
            查看全部
          </button>
        ) : rank.pdfUrl ? (
          <a className="rank__more" href={rank.pdfUrl} target="_blank" rel="noreferrer">
            打开 PDF
          </a>
        ) : (
          <button type="button" className="rank__more" disabled>
            查看全部
          </button>
        )}
      </div>

      <NoticeReader
        open={open}
        sections={sections}
        pdfUrl={rank.pdfUrl ?? null}
        title={title}
        onClose={() => setOpen(false)}
      />
    </div>
  )
}
