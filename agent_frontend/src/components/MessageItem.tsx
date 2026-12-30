import type { ChatMessage, ScoreForm } from '../types'
import AnalysisCard from './AnalysisCard'
import ScoreFormCard from './ScoreFormCard'
import ScoreRankCard from './ScoreRankCard'

interface Props {
  message: ChatMessage
  onFormSubmit: (messageId: string, form: ScoreForm) => void
  /** 设置里的头像 / 昵称，用于用户消息右侧头像 */
  userAvatar?: string
  userName?: string
  /** 顶栏定位得到的省份，表单没选过时直接带进去 */
  defaultProvince?: string
}

function RichText({ text }: { text: string }) {
  const blocks = text.split('\n\n').filter(Boolean)
  return (
    <>
      {blocks.map((block, i) => {
        const lines = block.split('\n')
        if (lines.every((l) => l.trim().startsWith('- '))) {
          return (
            <div className="bubble__list" key={i}>
              {lines.map((l, j) => (
                <p className="bubble__item" key={j}>
                  <span className="bubble__mark" aria-hidden="true" />
                  <span className="bubble__text">{l.replace(/^-\s*/, '')}</span>
                </p>
              ))}
            </div>
          )
        }
        const prevIsList = i > 0 && blocks[i - 1].startsWith('- ')
        return (
          <p className={prevIsList ? 'bubble__tail' : undefined} key={i}>
            {block}
          </p>
        )
      })}
    </>
  )
}

export default function MessageItem({ message, onFormSubmit, userAvatar, userName, defaultProvince }: Props) {
  const isUser = message.role === 'user'

  if (isUser) {
    // 没设头像就用昵称首字：默认昵称是「升本智选」，所以默认显示「升」；
    // 用户自己传了头像才显示头像
    const fallback = (userName || '升本智选').slice(0, 1)
    return (
      <div className="msg msg--user">
        <div className="msg__body">
          <div className="bubble bubble--user">{message.text}</div>
        </div>
        <div className="avatar avatar--user" aria-hidden="true">
          {userAvatar ? <img src={userAvatar} alt="" /> : fallback}
        </div>
      </div>
    )
  }

  return (
    <div className="msg msg--assistant">
      <div className="avatar" aria-hidden="true">
        <img src="/icon-192.png" alt="" />
      </div>
      <div className="msg__body">
        {message.text && (
          <div className="bubble">
            <RichText text={message.text} />
          </div>
        )}
        {message.form && (
          <ScoreFormCard
            form={message.form}
            defaultProvince={defaultProvince}
            onSubmit={(form) => onFormSubmit(message.id, form)}
          />
        )}
        {message.analysis && <AnalysisCard analysis={message.analysis} />}
        {message.rank && <ScoreRankCard rank={message.rank} />}
      </div>
    </div>
  )
}
