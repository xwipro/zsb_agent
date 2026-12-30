import { useEffect, useMemo, useState } from 'react'
import type { CandidateType, ScoreForm, SubjectScore } from '../types'
import { shortName } from '../data/provinces'
import { catalogProvinces, loadMajors, loadSubjects, majorsOf, subjectsOf, useCatalogVersion } from '../lib/catalog'
import { parseNum, uid } from '../lib/analyze'
import Picker from './Picker'
import { IconSpark } from './Icons'

interface Props {
  form: ScoreForm
  onSubmit: (form: ScoreForm) => void
  /** 顶栏定位到的省份，用户没选过省份时直接用它，省掉一次没必要的选择 */
  defaultProvince?: string
}

const CANDIDATE_TYPES: CandidateType[] = ['普通', '退役士兵', '建档立卡']

function toRows(form: ScoreForm): SubjectScore[] {
  return form.subjects.map((s) => ({ ...s }))
}

/** 分数即时校验：只收数字，超出满分或非法值直接清空 */
function sanitizeScore(raw: string, full: string): string {
  const cleaned = raw.replace(/[^\d.]/g, '')
  if (cleaned === '') return ''
  const num = Number(cleaned)
  const max = parseNum(full)
  if (!Number.isFinite(num) || num < 0) return ''
  if (max > 0 && num > max) return ''
  return cleaned
}

export default function ScoreFormCard({ form, onSubmit, defaultProvince }: Props) {
  // 省份 / 专业 / 科目目录都由接口下发，version 变化时重新取
  const version = useCatalogVersion()
  // 提交过的省份优先；没提交过就直接用定位来的省份，表单里不用再选一次
  const [province, setProvince] = useState(form.province || defaultProvince || '')
  const [major, setMajor] = useState(form.major)
  const [candidateType, setCandidateType] = useState<CandidateType>(form.candidateType ?? '普通')
  const [rows, setRows] = useState<SubjectScore[]>(() => toRows(form))
  const [errors, setErrors] = useState<string[]>([])
  // 「重新填写」只是本次会话里的临时展开，不落存储：刷新后回到上次提交的锁定态
  const [editing, setEditing] = useState(false)

  const locked = Boolean(form.submittedAt) && !editing

  const totals = useMemo(() => {
    const total = rows.reduce((s, r) => s + parseNum(r.score), 0)
    const full = rows.reduce((s, r) => s + parseNum(r.full), 0)
    return { total, full }
  }, [rows])

  // 科目与满分全部由数据库下发：省份 + 专业科类决定考哪三门，不给增删入口
  function updateRow(id: string, patch: Partial<SubjectScore>) {
    setErrors([])
    setRows((prev) => prev.map((r) => (r.id === id ? { ...r, ...patch } : r)))
  }

  useEffect(() => {
    loadMajors(province)
  }, [province])

  // 定位是异步拿到的：表单还是空的、用户也没动过省份时，定位回来就补进去
  useEffect(() => {
    if (!province && !form.province && !locked && defaultProvince) setProvince(defaultProvince)
  }, [defaultProvince, province, form.province, locked])

  /** 按专业取该专业的科目，接口回来之前先用本地同科类的兜底 */
  useEffect(() => {
    if (major) loadSubjects(major)
  }, [major])

  /** 科目表：专业一定，就把这一专业的科目铺开，同名科目保留已填分数 */
  function fillRows(majorName: string) {
    const plan = subjectsOf(majorName)
    if (!plan || !plan.subjects.length) {
      setRows([])
      return
    }
    setRows((prev) => {
      const scores = new Map(prev.map((r) => [r.name, r.score]))
      return plan.subjects.map((s) => ({
        id: uid('sub'),
        name: s.name,
        score: scores.get(s.name) ?? '',
        full: s.full,
      }))
    })
  }

  // 专业接口回来（version 变化）后重新铺一次科目，把补到的分数保留住
  useEffect(() => {
    if (major) fillRows(major)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [major, version])

  function applyProvince(next: string) {
    setErrors([])
    setProvince(next)
    // 换省后专业必须重选，科目也随专业重新带出
    setMajor('')
    setRows([])
    loadMajors(next)
  }

  function applyMajor(next: string) {
    setErrors([])
    setMajor(next)
    loadSubjects(next)
    fillRows(next)
  }

  function submit() {
    const next: string[] = []
    if (!province) next.push('请选择报考省份')
    if (!major.trim()) next.push('请选择专科专业')
    if (major.trim() && rows.length === 0) next.push('该专业暂未配置考试科目，请换一个专业')
    rows.forEach((r) => {
      if (r.score.trim() === '') next.push(`请填写《${r.name}》的分数`)
      else if (parseNum(r.score) > parseNum(r.full)) next.push(`《${r.name}》的分数不能超过满分 ${r.full}`)
    })
    if (totals.full <= 0) next.push('各科满分合计需大于 0')
    setErrors(next)
    if (next.length) return

    onSubmit({
      province,
      major: major.trim(),
      candidateType,
      subjects: rows.map((r) => ({ ...r, name: r.name.trim(), score: r.score.trim(), full: r.full.trim() })),
      submittedAt: Date.now(),
    })
    setEditing(false)
  }

  /** 从上次提交的内容开始改，避免残留未提交的草稿 */
  function startEdit() {
    setProvince(form.province || defaultProvince || '')
    setMajor(form.major)
    setCandidateType(form.candidateType ?? '普通')
    setRows(toRows(form))
    setErrors([])
    setEditing(true)
  }

  if (locked) {
    const lockedTotals = form.subjects.reduce(
      (acc, s) => ({ total: acc.total + parseNum(s.score), full: acc.full + parseNum(s.full) }),
      { total: 0, full: 0 },
    )
    return (
      <div className="form-card form-card--locked">
        <div className="form-card__summary">
          <div>
            <h4>
              {shortName(form.province)} · {form.major || '未填专业'}
            </h4>
            <p className="muted">
              总分 <b>{lockedTotals.total}</b> / {lockedTotals.full}
            </p>
          </div>
          <button type="button" className="btn btn--ghost btn--sm" onClick={startEdit}>
            重新填写
          </button>
        </div>
        <ul className="chip-list">
          {form.subjects.map((s) => (
            <li key={s.id} className="chip">
              {s.name}
              <b>{s.score}</b>
              <span>/{s.full}</span>
            </li>
          ))}
        </ul>
      </div>
    )
  }

  return (
    <div className="form-card">
      <div className="form-card__head">
        <span className="tag tag--brand">
          <IconSpark size={13} /> 报考信息表
        </span>
        <h4>填写你的分数与报考省份</h4>
      </div>

      <div className="field-row">
        <div className="field">
          <span className="field__label">报考省份</span>
          <Picker
            ariaLabel="报考省份"
            placeholder="请选择省份"
            value={province}
            options={catalogProvinces().map((p) => ({ value: p.name, label: p.name }))}
            onSelect={applyProvince}
          />
        </div>
        <div className="field">
          <span className="field__label">专科专业</span>
          <Picker
            ariaLabel="专科专业"
            placeholder={province ? '请选择专科专业' : '请先选择省份'}
            value={major}
            options={majorsOf(province).map((m) => ({ value: m.name, label: m.name }))}
            onSelect={applyMajor}
          />
        </div>
      </div>

      <div className="field">
        <span className="field__label">考生类型</span>
        <div className="type-switch" role="radiogroup" aria-label="考生类型">
          {CANDIDATE_TYPES.map((t) => (
            <button
              key={t}
              type="button"
              role="radio"
              aria-checked={candidateType === t}
              className={`type-switch__opt ${candidateType === t ? 'is-on' : ''}`}
              onClick={() => {
                setErrors([])
                setCandidateType(t)
              }}
            >
              {t}
            </button>
          ))}
        </div>
      </div>

      <div className="score-table">
        <div className="score-table__head">
          <span>考试科目</span>
          <span>我的分数</span>
          <span>满分</span>
        </div>
        {rows.length === 0 && (
          <p className="score-table__empty">
            {province ? '选择专科专业后自动带出考试科目' : '选择报考省份与专科专业后自动带出考试科目'}
          </p>
        )}
        {rows.map((r) => (
          <div className="score-table__row" key={r.id}>
            <span className="score-table__name" title={r.name}>
              {r.name}
            </span>
            <input
              className="score-table__num"
              value={r.score}
              inputMode="numeric"
              onChange={(e) => updateRow(r.id, { score: sanitizeScore(e.target.value, r.full) })}
              placeholder="分数"
              aria-label={`${r.name} 我的分数`}
            />
            <span className="score-table__num score-table__num--fixed">{r.full}</span>
          </div>
        ))}
      </div>

      {errors.length > 0 && (
        <ul className="form-errors">
          {errors.map((e) => (
            <li key={e}>{e}</li>
          ))}
        </ul>
      )}

      <div className="form-card__foot">
        <div className="score-total">
          合计 <b>{totals.total}</b>
          <span>/ {totals.full}</span>
        </div>
        <div className="form-card__actions">
          <button type="button" className="btn btn--primary" onClick={submit}>
            开始分析
          </button>
        </div>
      </div>
    </div>
  )
}
