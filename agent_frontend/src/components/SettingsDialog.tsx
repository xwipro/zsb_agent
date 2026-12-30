import { useEffect, useRef, useState } from 'react'
import type { Settings } from '../types'
import { ApiError, bindEmail, updateProfile, uploadAvatar } from '../lib/api'
import { IconClose } from './Icons'

interface Props {
  open: boolean
  settings: Settings
  account?: string
  /** 当前账号绑定的邮箱，没绑就是 null */
  email?: string | null
  onClose: () => void
  onChange: (patch: Partial<Settings>) => void
  onEmailChanged: (email: string) => void
  onExitAccount: () => void
  onDeleteAccount: () => void
}

function Toggle({
  label,
  checked,
  onChange,
}: {
  label: string
  checked: boolean
  onChange: (v: boolean) => void
}) {
  return (
    <label className="setting-row">
      <span className="setting-row__text">
        <b>{label}</b>
      </span>
      <span className={`switch ${checked ? 'is-on' : ''}`} role="presentation">
        <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
        <span className="switch__dot" />
      </span>
    </label>
  )
}

/** 本地裁成 128×128 的 JPEG，再交给后端落盘；剪出来的 blob 直接上传，不存 base64 */
function cropAvatar(file: File): Promise<{ preview: string; blob: Blob }> {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(file)
    const img = new Image()
    img.onload = () => {
      const size = 128
      const canvas = document.createElement('canvas')
      canvas.width = size
      canvas.height = size
      const ctx = canvas.getContext('2d')
      if (!ctx) {
        URL.revokeObjectURL(url)
        reject(new Error('canvas unavailable'))
        return
      }
      const edge = Math.min(img.width, img.height)
      ctx.drawImage(img, (img.width - edge) / 2, (img.height - edge) / 2, edge, edge, 0, 0, size, size)
      URL.revokeObjectURL(url)
      canvas.toBlob(
        (blob) => {
          if (!blob) {
            reject(new Error('encode failed'))
            return
          }
          resolve({ preview: canvas.toDataURL('image/jpeg', 0.86), blob })
        },
        'image/jpeg',
        0.86,
      )
    }
    img.onerror = () => {
      URL.revokeObjectURL(url)
      reject(new Error('image decode failed'))
    }
    img.src = url
  })
}

function DialogBody({
  settings,
  account,
  email,
  onClose,
  onChange,
  onEmailChanged,
  onExitAccount,
  onDeleteAccount,
}: Props) {
  const [confirmingExit, setConfirmingExit] = useState(false)
  const [confirmingDelete, setConfirmingDelete] = useState(false)
  const [editing, setEditing] = useState(false)
  const [draftName, setDraftName] = useState(settings.profileName)
  const [draftAvatar, setDraftAvatar] = useState(settings.avatar)
  // 新选的图先拿在手里，点保存才上传，取消就什么都不发
  const [draftBlob, setDraftBlob] = useState<Blob | null>(null)
  // 邮箱只显示脱敏串，输入框留空表示不改，填了才换绑
  const [draftEmail, setDraftEmail] = useState('')
  const [emailError, setEmailError] = useState('')
  const [emailBusy, setEmailBusy] = useState(false)
  const [saving, setSaving] = useState(false)
  const fileRef = useRef<HTMLInputElement>(null)

  useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (e.key !== 'Escape') return
      // 确认框优先关闭，不直接关掉整个设置
      if (confirmingDelete) {
        setConfirmingDelete(false)
        return
      }
      if (confirmingExit) {
        setConfirmingExit(false)
        return
      }
      onClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose, confirmingExit, confirmingDelete])

  function startEdit() {
    setDraftName(settings.profileName)
    setDraftAvatar(settings.avatar)
    setDraftBlob(null)
    setDraftEmail('')
    setEmailError('')
    setSaving(false)
    setEditing(true)
    setConfirmingExit(false)
  }

  async function saveProfile() {
    if (saving) return
    const name = draftName.trim() || '同学'
    setSaving(true)
    setEmailError('')

    // 头像 → 后端 upload 目录，库里只留路径；昵称 → app_user.display_name
    let avatarUrl = settings.avatar
    if (draftBlob) {
      try {
        const res = await uploadAvatar(draftBlob)
        avatarUrl = res.avatar
        setDraftBlob(null)
      } catch (err) {
        setEmailError(err instanceof ApiError ? err.message : '头像上传失败，请稍后再试')
        setSaving(false)
        return
      }
    }

    if (name !== settings.profileName) {
      try {
        const res = await updateProfile(name)
        onChange({ profileName: res.displayName, avatar: avatarUrl })
      } catch (err) {
        setEmailError(err instanceof ApiError ? err.message : '昵称保存失败，请稍后再试')
        setSaving(false)
        return
      }
    } else if (avatarUrl !== settings.avatar) {
      onChange({ profileName: name, avatar: avatarUrl })
    }

    // 邮箱是找回密码的唯一入口，改了就要立刻落库，不能只改界面
    const mail = draftEmail.trim().toLowerCase()
    if (mail && mail !== (email ?? '').toLowerCase()) {
      setEmailBusy(true)
      try {
        const res = await bindEmail(mail)
        onEmailChanged(res.email)
      } catch (err) {
        setEmailError(err instanceof ApiError ? err.message : '邮箱保存失败，请稍后再试')
        setEmailBusy(false)
        setSaving(false)
        return
      }
      setEmailBusy(false)
    }
    setSaving(false)
    setEditing(false)
  }

  async function pickAvatar(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    try {
      const cropped = await cropAvatar(file)
      setDraftAvatar(cropped.preview)
      setDraftBlob(cropped.blob)
    } catch {
      setDraftAvatar(settings.avatar)
      setDraftBlob(null)
    }
  }

  return (
    <div className="overlay" onMouseDown={onClose}>
      <div
        className="dialog"
        role="dialog"
        aria-modal="true"
        aria-label="设置"
        onMouseDown={(e) => e.stopPropagation()}
      >
        <header className="dialog__head">
          <h3>设置</h3>
          <button type="button" className="icon-btn" onClick={onClose} aria-label="关闭">
            <IconClose size={17} />
          </button>
        </header>

        <section className="dialog__section">
          <div className="account">
            <span className="account__avatar">
              {settings.avatar ? (
                <img src={settings.avatar} alt="头像" />
              ) : (
                settings.profileName.slice(0, 1)
              )}
            </span>
            <div className="account__meta">
              <b>{settings.profileName}</b>
              <span>{account ? `账号 · ${account}` : '本机账号'}</span>
              {email ? <span>邮箱 · {email}</span> : null}
            </div>
            <button type="button" className="btn btn--ghost btn--sm" onClick={startEdit}>
              修改资料
            </button>
            <button
              type="button"
              className="btn btn--danger-soft btn--sm"
              onClick={() => {
                setEditing(false)
                setConfirmingExit(true)
              }}
            >
              退出登录
            </button>
          </div>

          {editing ? (
            <div className="profile-edit">
              <button
                type="button"
                className="profile-edit__avatar"
                onClick={() => fileRef.current?.click()}
                title="更换头像"
              >
                {draftAvatar ? <img src={draftAvatar} alt="" /> : <span>＋</span>}
              </button>
              <input
                ref={fileRef}
                type="file"
                accept="image/*"
                className="visually-hidden"
                onChange={pickAvatar}
              />
              <input
                className="profile-edit__input"
                value={draftName}
                maxLength={16}
                placeholder="昵称"
                onChange={(e) => setDraftName(e.target.value)}
              />
              <input
                className="profile-edit__input"
                type="email"
                value={draftEmail}
                placeholder={email ? `已绑定 ${email}，填新邮箱可换绑` : '邮箱，找回密码用'}
                autoComplete="email"
                onChange={(e) => setDraftEmail(e.target.value)}
              />
              <button type="button" className="btn btn--ghost btn--sm" onClick={() => setEditing(false)}>
                取消
              </button>
              <button
                type="button"
                className="btn btn--primary btn--sm"
                onClick={saveProfile}
                disabled={emailBusy || saving}
              >
                {emailBusy || saving ? '保存中…' : '保存'}
              </button>
            </div>
          ) : null}
          {emailError ? <div className="form-errors">{emailError}</div> : null}
        </section>

        <section className="dialog__section">
          <div className="dialog__section-title">外观</div>
          <div className="setting-row">
            <b>主题</b>
            <span className="segmented">
              <button
                type="button"
                className={`segmented__opt ${settings.theme === 'dark' ? '' : 'is-on'}`}
                onClick={() => onChange({ theme: 'light' })}
              >
                浅色
              </button>
              <button
                type="button"
                className={`segmented__opt ${settings.theme === 'dark' ? 'is-on' : ''}`}
                onClick={() => onChange({ theme: 'dark' })}
              >
                深色
              </button>
            </span>
          </div>
        </section>

        <section className="dialog__section">
          <div className="dialog__section-title">发送与交互</div>
          <div className="setting-row">
            <b>发送快捷键</b>
            <span className="segmented">
              <button
                type="button"
                className={`segmented__opt ${settings.sendWithCtrlEnter ? '' : 'is-on'}`}
                onClick={() => onChange({ sendWithCtrlEnter: false })}
              >
                Enter
              </button>
              <button
                type="button"
                className={`segmented__opt ${settings.sendWithCtrlEnter ? 'is-on' : ''}`}
                onClick={() => onChange({ sendWithCtrlEnter: true })}
              >
                Ctrl + Enter
              </button>
            </span>
          </div>
          <Toggle
            label="回复完成提示音"
            checked={settings.notifySound}
            onChange={(v) => onChange({ notifySound: v })}
          />
        </section>

        <section className="dialog__section">
          <div className="dialog__section-title">危险操作</div>
          <div className="danger-row">
            <div className="danger-row__text">
              <b>注销账号</b>
              <span>清空该账号名下的全部对话与设置。</span>
            </div>
            <button
              type="button"
              className="btn btn--danger-soft btn--sm"
              onClick={() => {
                setEditing(false)
                setConfirmingDelete(true)
              }}
            >
              注销账号
            </button>
          </div>
        </section>

        <p className="dialog__note dialog__note--foot">
          对话记录和这些设置都保存在你的账号里，换设备登录也能看到，本机不存副本。
        </p>

        <footer className="dialog__foot">
          <button type="button" className="btn btn--primary btn--sm" onClick={onClose}>
            完成
          </button>
        </footer>

        {confirmingExit && (
          <div className="confirm" role="presentation">
            <div
              className="confirm__box"
              role="alertdialog"
              aria-modal="true"
              aria-label="确认退出登录"
            >
              <h4>确认退出登录？</h4>
              <p>退出后需要重新登录，对话和设置会保留在你的账号里。</p>
              <div className="confirm__actions">
                <button
                  type="button"
                  className="btn btn--ghost btn--sm"
                  onClick={() => setConfirmingExit(false)}
                >
                  取消
                </button>
                <button type="button" className="btn btn--danger btn--sm" onClick={onExitAccount}>
                  确认退出
                </button>
              </div>
            </div>
          </div>
        )}

        {confirmingDelete && (
          <div className="confirm" role="presentation">
            <div
              className="confirm__box"
              role="alertdialog"
              aria-modal="true"
              aria-label="确认注销账号"
            >
              <h4>确认注销账号？</h4>
              <p>注销后这个账号名下的全部对话与设置都会被删除，无法恢复。</p>
              <div className="confirm__actions">
                <button
                  type="button"
                  className="btn btn--ghost btn--sm"
                  onClick={() => setConfirmingDelete(false)}
                >
                  取消
                </button>
                <button type="button" className="btn btn--danger btn--sm" onClick={onDeleteAccount}>
                  立即注销
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  )
}

export default function SettingsDialog(props: Props) {
  if (!props.open) return null
  return <DialogBody {...props} />
}
