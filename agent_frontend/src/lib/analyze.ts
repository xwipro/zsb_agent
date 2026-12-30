import type { Analysis, AnalysisTier, ScoreForm, SchoolRef, TierLevel } from '../types'
import { getProvince } from '../data/provinces'

const REF_FULL = 450

export function parseNum(v: string): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}

export function formTotals(form: ScoreForm) {
  const total = form.subjects.reduce((s, it) => s + parseNum(it.score), 0)
  const full = form.subjects.reduce((s, it) => s + parseNum(it.full), 0)
  return { total, full, rate: full > 0 ? total / full : 0 }
}

export function analyzeForm(form: ScoreForm): Analysis {
  const { total, full, rate } = formTotals(form)
  const scaled = Math.round(rate * REF_FULL)
  const schools = [...getProvince(form.province).schools].sort((a, b) => (b.line ?? 0) - (a.line ?? 0))

  const chase: SchoolRef[] = []
  const steady: SchoolRef[] = []
  const safe: SchoolRef[] = []

  for (const s of schools) {
    const line = s.line ?? 0
    if (line > scaled + 8) chase.push(s)
    else if (line >= scaled - 30) steady.push(s)
    else safe.push(s)
  }

  const tiers: AnalysisTier[] = [
    { level: '冲刺', schools: chase.slice(-2).reverse() },
    { level: '稳妥', schools: steady.slice(0, 2) },
    { level: '保底', schools: safe.slice(0, 2) },
  ]

  const counts: Record<TierLevel, number> = {
    冲刺: chase.length,
    稳妥: steady.length,
    保底: safe.length,
  }

  // 建议只谈「怎么填」，分数既定不再给提分建议
  const advice: string[] = []
  const hardChase = chase[0]
  const lastSafe = safe[safe.length - 1]

  if (counts.冲刺 === 0 && counts.稳妥 === 0) {
    advice.push(
      `你的折算分高出 ${form.province} 示例库所有院校 30 分以上，志愿可直接按院校层次从高到低排，末尾留 1 所计划量大的院校兜底即可。`,
    )
  } else if (counts.冲刺 === 0) {
    advice.push(
      `你的折算分已高于 ${form.province} 示例库中所有院校的参考线，志愿全部落在稳妥与保底之间，稳妥院校填前、保底院校垫底即可。`,
    )
  } else if (counts.保底 === 0) {
    advice.push(
      `分数贴着参考线，示例库中没有低于你 30 分以上的保底院校，建议以稳妥院校为主，冲稳比例控制在 1:2 以内，并考虑接受专业调剂。`,
    )
  } else {
    advice.push(
      `按你的折算分，可填「冲 ${Math.min(counts.冲刺, 2)} + 稳 ${Math.min(counts.稳妥, 2)} + 保 ${Math.min(counts.保底, 2)}」：冲刺院校放前两位争取，稳妥院校占中段主力，保底留 1 所压在最后兜底。`,
    )
  }

  if (hardChase) {
    const gap = (hardChase.line ?? 0) - scaled
    advice.push(
      `${hardChase.name} 参考线 ${hardChase.line ?? 0}，比你高 ${gap} 分，是冲刺档里最难的一所，建议只作第一志愿尝试，并勾选服从专业调剂。`,
    )
  }

  if (lastSafe && scaled - (lastSafe.line ?? 0) >= 40) {
    advice.push(
      `${lastSafe.name} 参考线 ${lastSafe.line ?? 0}，比你低 ${scaled - (lastSafe.line ?? 0)} 分，兜底足够稳，适合放在志愿表最后一位。`,
    )
  }

  if (form.candidateType === '退役士兵') {
    advice.push(
      '退役士兵在多数省份单列招生计划，部分省份可免文化课、改考职业技能综合，报名前先看本省的退役士兵招生办法。',
    )
  } else if (form.candidateType === '建档立卡') {
    advice.push(
      '建档立卡考生走单列专项计划，参考线通常低于普通类，专项院校与普通志愿分开填报，别漏填专项批次。',
    )
  }

  advice.push('专升本以省为单位统一组织，成绩与招生计划不跨省通用，务必按学籍所在省的招生政策报考。')

  return {
    province: form.province,
    major: form.major,
    candidateType: form.candidateType ?? '普通',
    total,
    full,
    rate,
    scaled,
    tiers,
    counts,
    advice,
  }
}

export function uid(prefix = 'id'): string {
  return `${prefix}_${Math.random().toString(36).slice(2, 9)}${Date.now().toString(36).slice(-4)}`
}
