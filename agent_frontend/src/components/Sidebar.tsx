import type { Session } from '../types'
import { IconChat, IconPanel, IconPlus, IconSettings, IconTrash } from './Icons'

interface Props {
  sessions: Session[]
  activeId: string
  collapsed: boolean
  onSelect: (id: string) => void
  onNew: () => void
  onDelete: (id: string) => void
  onOpenSettings: () => void
  onToggleCollapse: () => void
}

export default function Sidebar({
  sessions,
  activeId,
  collapsed,
  onSelect,
  onNew,
  onDelete,
  onOpenSettings,
  onToggleCollapse,
}: Props) {
  return (
    <aside className="sidebar">
      {/* 这里是产品标识：固定用品牌图标和产品名，不跟登录人走 */}
      <div className="brand">
        <div className="brand__mark">
          <img src="/icon-192.png" alt="" />
        </div>
        <div className="brand__text">
          <strong>升本智选</strong>
        </div>
      </div>

      <button type="button" className="new-chat" onClick={onNew} title="新建分析">
        <IconPlus size={16} />
        <span className="new-chat__label">新建分析</span>
      </button>

      <div className="sidebar__label">历史对话</div>

      <nav className="session-list">
        {sessions.length === 0 && <p className="session-empty">还没有对话记录</p>}
        {sessions.map((s) => (
          <div key={s.id} className={`session ${s.id === activeId ? 'is-active' : ''}`}>
            <button
              type="button"
              className="session__main"
              onClick={() => onSelect(s.id)}
              title={s.title}
            >
              <IconChat size={15} className="session__icon" />
              <span className="session__title">{s.title}</span>
            </button>
            <button
              type="button"
              className="session__del"
              onClick={() => onDelete(s.id)}
              aria-label="删除该对话"
            >
              <IconTrash size={14} />
            </button>
          </div>
        ))}
      </nav>

      <div className="sidebar__foot">
        <button
          type="button"
          className="side-action"
          onClick={onToggleCollapse}
          title={collapsed ? '展开侧栏' : '收起侧栏'}
          aria-label={collapsed ? '展开侧栏' : '收起侧栏'}
        >
          <IconPanel size={17} className={collapsed ? 'is-mirror' : ''} />
          <span className="side-action__label">{collapsed ? '展开侧栏' : '收起侧栏'}</span>
        </button>
        <button type="button" className="side-action" onClick={onOpenSettings} title="设置">
          <IconSettings size={17} />
          <span className="side-action__label">设置</span>
        </button>
      </div>
    </aside>
  )
}
