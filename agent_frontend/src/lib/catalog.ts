import { useSyncExternalStore } from 'react'
import { getMajors, getProvinces, getSubjects, type SubjectOption } from './api'
import { PROVINCES } from '../data/provinces'
import { MAJOR_GROUPS, majorCategoryOf } from '../data/majors'

/**
 * 省份 / 专业 / 科目的数据都来自后端：
 * - /provinces          只有省份名，不带科目
 * - /majors?province=   该省专科专业（带理工/文史标志）
 * - /subjects?major=    选定专业后才取考试科目（理工 → 高等数学，文史 → 大学语文）
 * 后端没响应时用本地四川清单垫底，保证表单不至于空着。
 */
export interface CatalogProvince {
  name: string
  short: string
}

export interface CatalogMajor {
  name: string
  category: string
}

export interface SubjectPlan {
  category: string
  subjects: SubjectOption[]
}

const SICHUAN_FALLBACK: CatalogProvince[] = PROVINCES.filter((p) => p.name === '四川省').map((p) => ({
  name: p.name,
  short: p.short,
}))

const SICHUAN_MAJOR_FALLBACK: CatalogMajor[] = MAJOR_GROUPS.flatMap((g) =>
  g.items.map((name) => ({ name, category: majorCategoryOf(name) })),
)

/** 本地兜底科目：后端不可用时按专业科类给出四川口径的三门 */
const FALLBACK_SUBJECTS: Record<string, SubjectOption[]> = {
  理工: [
    { name: '高等数学', full: '150' },
    { name: '计算机基础', full: '150' },
    { name: '大学英语', full: '150' },
  ],
  文史: [
    { name: '大学语文', full: '150' },
    { name: '计算机基础', full: '150' },
    { name: '大学英语', full: '150' },
  ],
}

let provinceList: CatalogProvince[] = SICHUAN_FALLBACK
/** 省份 -> 该省专业，四川先用本地清单垫着，接口回来再覆盖 */
const majorCache = new Map<string, CatalogMajor[]>([['四川省', SICHUAN_MAJOR_FALLBACK]])
/** 专业 -> 该专业的科目，取过一次就缓存 */
const subjectCache = new Map<string, SubjectPlan>()

let version = 0
const listeners = new Set<() => void>()

function emit() {
  version += 1
  listeners.forEach((fn) => fn())
}

export function subscribeCatalog(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/** 数据变更计数，作为 useSyncExternalStore 的快照 */
export function catalogVersion(): number {
  return version
}

export function catalogProvinces(): CatalogProvince[] {
  return provinceList
}

export function majorsOf(province: string): CatalogMajor[] {
  return majorCache.get(province) ?? []
}

/** 专业对应的科目：接口回来的优先，没回来就按本地科类兜底 */
export function subjectsOf(major: string): SubjectPlan | undefined {
  if (!major) return undefined
  const hit = subjectCache.get(major)
  if (hit && hit.subjects.length) return hit
  const category = majorCategoryOf(major)
  const local = FALLBACK_SUBJECTS[category]
  return local ? { category, subjects: local } : undefined
}

let loadingProvinces = false
let provincesLoaded = false

/** 登录后调用一次，拉省份列表 */
export function loadCatalog() {
  if (loadingProvinces || provincesLoaded) return
  loadingProvinces = true
  getProvinces()
    .then((list) => {
      if (!list.length) return
      provinceList = list.map((p) => ({ name: p.name, short: p.short ?? p.name }))
      provincesLoaded = true
      emit()
    })
    .catch(() => {
      /* 离线时保持本地兜底 */
    })
    .finally(() => {
      loadingProvinces = false
    })
}

const requestedMajors = new Set<string>()

/** 选定省份后拉该省专业，同一省份只请求一次 */
export function loadMajors(province: string) {
  if (!province || requestedMajors.has(province)) return
  requestedMajors.add(province)
  getMajors(province)
    .then((groups) => {
      const flat = groups.flatMap((g) =>
        g.majors.map((name) => ({ name, category: g.category ?? '理工' })),
      )
      if (flat.length) {
        majorCache.set(province, flat)
        emit()
      }
    })
    .catch(() => {
      /* 保持已有兜底 */
    })
}

const requestedSubjects = new Set<string>()

/** 选定专业后拉该专业的考试科目，同一专业只请求一次 */
export function loadSubjects(major: string) {
  const name = major?.trim()
  if (!name || requestedSubjects.has(name)) return
  requestedSubjects.add(name)
  getSubjects(name)
    .then((plan) => {
      if (!plan || !plan.subjects?.length) return
      subjectCache.set(name, plan)
      emit()
    })
    .catch(() => {
      /* 保持本地兜底 */
    })
}

export function useCatalogVersion(): number {
  return useSyncExternalStore(subscribeCatalog, catalogVersion, catalogVersion)
}
