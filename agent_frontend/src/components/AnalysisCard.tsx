import { useEffect, useState } from 'react'
import type { Analysis, BachelorGroup, SchoolMajorStat, SchoolRef } from '../types'
import { getBachelorMajors } from '../lib/api'
import { shortName } from '../data/provinces'
import { IconSchool, IconExternal } from './Icons'

const levelClass: Record<string, string> = {
  冲刺: 'tier--chase',
  稳妥: 'tier--steady',
  保底: 'tier--safe',
}

const emptyHint: Record<string, string> = {
  冲刺: '已收录院校中暂无更高分的对口专业，可放宽专业选择',
  稳妥: '你的折算分附近暂无已公布录取分的对口专业，建议扩大院校范围',
  保底: '分数低于已收录院校对口专业的最低分，可优先考虑计划量大的民办院校',
}

/** 分数可能带小数，整数就干着显示；没公布就是 -，不猜（老会话里推算过的值也当作没公布） */
const scoreText = (v: number | null | undefined, estimated?: boolean) => {
  if (estimated || v == null) return '-'
  return String(Math.abs(v - Math.round(v)) < 0.05 ? Math.round(v) : Math.round(v * 10) / 10)
}

const planText = (v: number | null | undefined) => (v == null ? '-' : String(v))

/** 校区名太长就截一段，鼠标悬停看全称 */
const shortCampus = (campus: string) => (campus.length > 12 ? `${campus.slice(0, 12)}…` : campus)

/** 该专业某一年那一行；旧会话没有 stats，用老的 year/minScore 兜底 */
const statOf = (m: { stats?: SchoolMajorStat[]; year?: number }, year: number): SchoolMajorStat | undefined =>
  m.stats?.find((s) => s.year === year)

/** 卡片里出现的年份，倒序（2026、2025） */
const yearsOf = (schools: SchoolRef[]): number[] => {
  const set = new Set<number>()
  schools.forEach((s) =>
    s.majors?.forEach((m) => {
      m.stats?.forEach((st) => set.add(st.year))
      if (!m.stats && m.year) set.add(m.year)
    }),
  )
  const list = [...set].sort((a, b) => b - a)
  return list.length > 0 ? list : [new Date().getFullYear()]
}

export default function AnalysisCard({ analysis }: { analysis: Analysis }) {
  // 历史会话里存的是旧结构，缺对照数据时按专业补拉一次
  const [bachelor, setBachelor] = useState<BachelorGroup[] | undefined>(analysis.bachelorMajors)
  const [bachelorTotal, setBachelorTotal] = useState<number | undefined>(analysis.bachelorTotal)

  useEffect(() => {
    if (bachelor && bachelor.length > 0) return
    if (!analysis.major) return
    let alive = true
    getBachelorMajors(analysis.major, analysis.province)
      .then((res) => {
        if (!alive) return
        setBachelor(res.groups ?? [])
        setBachelorTotal(res.total ?? 0)
      })
      .catch(() => {})
    return () => {
      alive = false
    }
  }, [analysis.major, analysis.province])

  // 卡片上一共放了多少院校、多少个专业行（和 7zedu 表里的行数对齐，避免「10 行只出 8 张卡」的误解）
  const schoolTotal = analysis.tiers.reduce((n, t) => n + t.schools.length, 0)
  const rowTotal = analysis.tiers.reduce(
    (n, t) => n + t.schools.reduce((m, s) => m + (s.majors?.length ?? 0), 0),
    0,
  )

  return (
    <div className="analysis-card">
      <div className="analysis-card__head">        <div className="analysis-card__title">
          <div className="analysis-card__tags">
            <span className="tag tag--brand">
              <IconSchool size={13} /> 院校分析
            </span>
            {analysis.candidateType && analysis.candidateType !== '普通' && (
              <span className="tag tag--soft">{analysis.candidateType}批</span>
            )}
          </div>
          <h4>
            {shortName(analysis.province)} · {analysis.major || '未填专业'}
          </h4>
        </div>
        <div className="analysis-card__meta">
          {schoolTotal} 所院校 · {rowTotal} 个专业行
        </div>
      </div>

      <p className="bachelor-line">
        <span className="bachelor-line__label">可报本科</span>
        {bachelor && bachelor.length > 0 ? (
          bachelor.map((g) => (
            <span className="bachelor-line__item" key={g.cutCategory}>
              {g.cutCategory}
              {g.examSubjects ? `（${g.examSubjects}）` : ''}
            </span>
          ))
        ) : (
          <span className="bachelor-line__item">暂未匹配到对照目录</span>
        )}
        {bachelorTotal ? (
          <span className="bachelor-line__total">共 {bachelorTotal} 个专业</span>
        ) : null}
      </p>

      <div className="tiers">
        {analysis.tiers.map((tier) => {
          const years = yearsOf(tier.schools)
          const latest = years[0]
          const prev = years[1]
          return (
          <section
            className={`tier ${levelClass[tier.level]}${tier.schools.length === 0 ? ' tier--empty' : ''}`}
            key={tier.level}
          >
            <div className="tier__head">
              <span className="tier__level">{tier.level}</span>
              {tier.schools.length > 0 && (
                <span className="tier__count">{tier.schools.length} 所</span>
              )}
            </div>
            {tier.schools.length === 0 ? (
              <p className="tier__empty">{emptyHint[tier.level]}</p>
            ) : (
              <div className="tier__list">
                {tier.schools.map((s) => (
                  <div className="school" key={s.name}>
                    <div className="school__top">
                      <span className="school__name">
                        {s.name}
                        {s.campus && (
                          <span className="school__campus" title={s.campus}>
                            （{shortCampus(s.campus)}）
                          </span>
                        )}
                      </span>
                      <span className="school__meta">
                        <span className="school__type">{s.type}</span>
                        {s.website && (
                          <a
                            className="school__site"
                            href={s.website}
                            target="_blank"
                            rel="noreferrer"
                            title={`${s.name}官网（招生章程、分专业计划以官网为准）`}
                          >
                            官网
                            <IconExternal size={11} />
                          </a>
                        )}
                      </span>
                    </div>
                    {s.majors && s.majors.length > 0 ? (
                      <div className={`school__table${prev ? '' : ' school__table--single'}`}>
                        <div className="school__th">
                          <span>专业</span>
                          <span>{latest} 计划</span>
                          <span>{latest} 最低</span>
                          <span>{latest} 平均</span>
                          <span>{latest} 最高</span>
                          {prev && <span>{prev} 最低</span>}
                          <span>学费</span>
                        </div>
                        {s.majors.map((m) => {
                          const cur = statOf(m, latest)
                          const old = prev ? statOf(m, prev) : undefined
                          const legacy = !m.stats
                          const campus = !s.campus ? cur?.campus || old?.campus : null
                          const tuition = cur?.tuition ?? old?.tuition
                          return (
                            <div className="school__tr" key={`${s.name}-${m.name}`}>
                              <span className="cell-name" title={m.name}>
                                {m.name}
                                {campus && (
                                  <span className="cell-campus" title={campus}>
                                    （{shortCampus(campus)}）
                                  </span>
                                )}
                              </span>
                              <span className="cell-plan" title={`${latest} 年招生计划`}>
                                {planText(legacy ? m.plan : cur?.plan)}
                              </span>
                              <span className="cell-min" title={`${latest} 年最低录取分（未公布显示 -）`}>
                                {scoreText(legacy ? m.minScore : cur?.minScore, cur?.estimated)}
                              </span>
                              <span className="cell-avg" title={`${latest} 年平均录取分（未公布显示 -）`}>
                                {scoreText(legacy ? null : cur?.avgScore)}
                              </span>
                              <span className="cell-max" title={`${latest} 年最高录取分（未公布显示 -）`}>
                                {scoreText(legacy ? null : cur?.maxScore)}
                              </span>
                              {prev && (
                                <span className="cell-min cell-min--prev" title={`${prev} 年最低录取分`}>
                                  {scoreText(legacy ? null : old?.minScore, old?.estimated)}
                                </span>
                              )}
                              <span className="cell-tuition" title="学费（元/年）">
                                {planText(legacy ? null : tuition)}
                              </span>
                            </div>
                          )
                        })}
                      </div>
                    ) : (
                      <p className="school__no-major">暂无对口专业招生数据</p>
                    )}
                  </div>
                ))}
              </div>
            )}
          </section>
          )
        })}
      </div>

      <section className="advice">
        <h4 className="advice__title">分析与建议</h4>

        <div className="advice__lead">
          <span className="advice__tag">策略</span>
          <p>{analysis.advice[0]}</p>
        </div>

        <div className="notes">
          <blockquote className="advice-quote">
            {analysis.advice
              .slice(1)
              .filter((a) => !a.startsWith('范围'))
              .map((a) => (
                <p key={a}>{a}</p>
              ))}
          </blockquote>
          {analysis.advice
            .filter((a) => a.startsWith('范围'))
            .map((a) => (
              <p className="notes__foot" key={a}>
                {a}
              </p>
            ))}
        </div>
      </section>
    </div>
  )
}
