import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, forgotPassword, login, resetPassword } from '../lib/api'
import type { AuthUser, ForgotResult } from '../lib/api'

type Mode = 'login' | 'forgot'

function mmss(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds))
  const m = Math.floor(s / 60)
  const r = s % 60
  return `${m}:${String(r).padStart(2, '0')}`
}

/** 密码规则：长度 + 四类字符里至少三类，纯本地校验，服务端只收散列 */
export function passwordChecks(pw: string) {
  const classes = [
    /[a-z]/.test(pw),
    /[A-Z]/.test(pw),
    /\d/.test(pw),
    /[^A-Za-z0-9]/.test(pw),
  ]
  const kinds = classes.filter(Boolean).length
  return {
    length: pw.length >= 8,
    long: pw.length >= 12,
    kinds,
    ok: pw.length >= 8 && kinds >= 3,
    level: pw.length === 0 ? 0 : pw.length < 8 ? 1 : kinds <= 2 ? 2 : kinds === 3 ? 3 : 4,
  }
}

const LEVEL_TEXT = ['', '太弱', '偏弱', '够用', '很强']

export default function LoginPage({
  onLogin,
  notice,
}: {
  onLogin: (user: AuthUser) => void
  notice?: string
}) {
  const [mode, setMode] = useState<Mode>('login')
  const [username, setUsername] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [code, setCode] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [confirm, setConfirm] = useState('')
  const [info, setInfo] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  /** 被限流时剩余锁定秒数，到 0 自动恢复可登录 */
  const [lockLeft, setLockLeft] = useState(0)
  /** 验证码重发倒计时（秒）：服务端 150 秒内不让再发，按钮跟着锁 */
  const [codeLeft, setCodeLeft] = useState(0)
  /** 重置密码被限流时的剩余秒数 */
  const [resetLeft, setResetLeft] = useState(0)

  const strength = passwordChecks(newPassword)

  useEffect(() => {
    if (lockLeft <= 0) return
    const timer = window.setInterval(() => {
      setLockLeft((v) => {
        if (v <= 1) {
          setError('')
          return 0
        }
        return v - 1
      })
    }, 1000)
    return () => window.clearInterval(timer)
  }, [lockLeft > 0])

  useEffect(() => {
    if (codeLeft <= 0) return
    const timer = window.setInterval(() => {
      setCodeLeft((v) => Math.max(0, v - 1))
    }, 1000)
    return () => window.clearInterval(timer)
  }, [codeLeft > 0])

  useEffect(() => {
    if (resetLeft <= 0) return
    const timer = window.setInterval(() => {
      setResetLeft((v) => {
        if (v <= 1) {
          setError('')
          return 0
        }
        return v - 1
      })
    }, 1000)
    return () => window.clearInterval(timer)
  }, [resetLeft > 0])

  function switchMode(next: Mode) {
    setMode(next)
    setError('')
    setInfo('')
    setCode('')
    setNewPassword('')
    setConfirm('')
    setCodeLeft(0)
  }

  async function handleLogin(e: FormEvent) {
    e.preventDefault()
    if (busy || lockLeft > 0) return
    if (!username.trim() || !password) {
      setError('请输入账号和密码')
      return
    }
    setBusy(true)
    setError('')
    try {
      const res = await login(username.trim(), password)
      onLogin(res.user)
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        const left = err.retryAfter ?? 60
        setLockLeft(left)
        setError(`登录太频繁，${mmss(left)} 后可再试`)
      } else {
        setError(err instanceof ApiError ? err.message : '登录失败，请稍后再试')
      }
    } finally {
      setBusy(false)
    }
  }

  async function handleSendCode(e: FormEvent) {
    e.preventDefault()
    if (busy || codeLeft > 0) return
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/.test(email.trim())) {
      setError('请填写能收信的邮箱')
      return
    }
    setBusy(true)
    setError('')
    setInfo('')
    try {
      const res: ForgotResult = await forgotPassword(email.trim())
      setInfo(res.message ?? `验证码已发送，${res.expireSeconds ?? 150} 秒内有效`)
      // 服务端同样按这个秒数挡重发，前端按钮只是把这层状态显示出来
      setCodeLeft(res.retryAfter && res.retryAfter > 0 ? res.retryAfter : 150)
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        const left = err.retryAfter ?? 150
        setCodeLeft(left)
        setError(`验证码已发送，${mmss(left)} 后可重发`)
      } else {
        setError(err instanceof ApiError ? err.message : '发送失败，请稍后再试')
      }
    } finally {
      setBusy(false)
    }
  }

  async function handleReset(e: FormEvent) {
    e.preventDefault()
    if (busy || resetLeft > 0) return
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/.test(email.trim())) {
      setError('请填写邮箱')
      return
    }
    if (!code.trim()) {
      setError('请输入验证码')
      return
    }
    if (!strength.ok) {
      setError('新密码要至少 8 位，并包含大小写字母、数字、符号中的三类')
      return
    }
    if (newPassword !== confirm) {
      setError('两次输入的密码不一致')
      return
    }
    setBusy(true)
    setError('')
    try {
      await resetPassword(email.trim(), code.trim(), newPassword)
      setMode('login')
      setPassword('')
      setCode('')
      setNewPassword('')
      setConfirm('')
      setInfo('密码已重置，用新密码登录')
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        const left = err.retryAfter ?? 60
        setResetLeft(left)
        setError(`重置太频繁，${mmss(left)} 后可再试`)
      } else {
        setError(err instanceof ApiError ? err.message : '重置失败，请稍后再试')
      }
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="auth">
      <div className="auth__card">
        <div className="auth__brand">
          <div className="auth__logo">
            <img src="/icon-192.png" alt="" />
          </div>
          <div>
            <strong>升本智选</strong>
            <span>专升本院校分析</span>
          </div>
        </div>

        <h1 className="auth__title">{mode === 'login' ? '登录' : '找回密码'}</h1>
        {mode === 'login' && <p className="auth__sub">用学校发的账号登录，账号由管理人员开通。</p>}

        {mode === 'login' ? (
          <form className="auth__form" onSubmit={handleLogin}>
            <label className="auth__field">
              <span>账号</span>
              <input
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder="请输入账号"
                autoComplete="username"
                autoFocus
              />
            </label>
            <label className="auth__field">
              <span>密码</span>
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="请输入密码"
                autoComplete="current-password"
              />
            </label>

            {lockLeft > 0 ? (
              <div className="auth__error">登录太频繁，{mmss(lockLeft)} 后可再试</div>
            ) : (
              error && <div className="auth__error">{error}</div>
            )}
            {lockLeft === 0 && !error && (info || notice) && (
              <div className="auth__info">{info || notice}</div>
            )}

            <button type="submit" className="auth__submit" disabled={busy || lockLeft > 0}>
              {busy ? '登录中…' : lockLeft > 0 ? `${mmss(lockLeft)} 后可登录` : '登录'}
            </button>

            <div className="auth__links">
              <button type="button" className="auth__link" onClick={() => switchMode('forgot')}>
                忘记密码？
              </button>
            </div>
          </form>
        ) : (
          <form className="auth__form" onSubmit={handleReset}>
            <label className="auth__field">
              <span>邮箱</span>
              <input
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="账号绑定的邮箱"
                autoComplete="email"
                autoFocus
              />
            </label>
            <label className="auth__field">
              <span>验证码</span>
              <div className="auth__code">
                <input
                  value={code}
                  onChange={(e) => setCode(e.target.value)}
                  placeholder="6 位验证码"
                  inputMode="numeric"
                />
                <button type="button" onClick={handleSendCode} disabled={busy || codeLeft > 0}>
                  {codeLeft > 0 ? `${mmss(codeLeft)} 后重发` : '获取验证码'}
                </button>
              </div>
            </label>
            <label className="auth__field">
              <span>新密码</span>
              <input
                type="password"
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                placeholder="至少 8 位，混合字符"
                autoComplete="new-password"
              />
            </label>

            {newPassword ? (
              <div className="pw">
                <div className={`pw__track pw__track--lv${strength.level}`}>
                  <i />
                  <i />
                  <i />
                  <i />
                </div>
                <span className={`pw__text pw__text--lv${strength.level}`}>
                  强度：{LEVEL_TEXT[strength.level]}
                </span>
              </div>
            ) : null}
            <ul className="pw__rules">
              <li className={strength.length ? 'is-ok' : ''}>至少 8 位，12 位以上更稳</li>
              <li className={strength.kinds >= 3 ? 'is-ok' : ''}>
                大写、小写、数字、符号里至少三类
              </li>
              <li>不要用姓名、生日、手机号这类别人猜得到的组合</li>
            </ul>

            <label className="auth__field">
              <span>确认新密码</span>
              <input
                type="password"
                value={confirm}
                onChange={(e) => setConfirm(e.target.value)}
                placeholder="再输一次"
                autoComplete="new-password"
              />
            </label>

            {info && <div className="auth__info">{info}</div>}
            {error && <div className="auth__error">{error}</div>}

            <button type="submit" className="auth__submit" disabled={busy || resetLeft > 0}>
              {busy ? '提交中…' : resetLeft > 0 ? `${mmss(resetLeft)} 后可重置` : '重置密码'}
            </button>

            <div className="auth__links">
              <button type="button" className="auth__link" onClick={() => switchMode('login')}>
                返回登录
              </button>
            </div>
          </form>
        )}
      </div>
    </div>
  )
}
