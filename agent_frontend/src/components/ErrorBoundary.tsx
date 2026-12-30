import { Component, type ReactNode } from 'react'

interface Props {
  children: ReactNode
}

interface State {
  error: Error | null
}

/** 兜底：任何渲染异常都给出可恢复界面，不再整页白屏 */
export class ErrorBoundary extends Component<Props, State> {
  state: State = { error: null }

  static getDerivedStateFromError(error: Error): State {
    return { error }
  }

  render() {
    const { error } = this.state
    if (!error) return this.props.children
    return (
      <div className="crash">
        <h2 className="crash__title">页面出了点问题</h2>
        <p className="crash__msg">{error.message}</p>
        <div className="crash__actions">
          <button
            type="button"
            className="btn btn--primary"
            onClick={() => {
              this.setState({ error: null })
              location.reload()
            }}
          >
            重新加载
          </button>
          <button
            type="button"
            className="btn btn--ghost"
            onClick={() => {
              localStorage.clear()
              location.reload()
            }}
          >
            清空本地数据并重载
          </button>
        </div>
      </div>
    )
  }
}
