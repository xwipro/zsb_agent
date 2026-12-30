import type { Analysis, ChatMessage, SchoolMajor, SchoolRef, Session, Settings } from '../types'
import { PROVINCES } from '../data/provinces'

/**
 * 本机不存任何业务数据，localStorage 只剩 api.ts 里的登录 token：
 * - 对话存后端（/api/history），换设备登录也能看到；
 * - 设置存后端（/api/settings），一个账号一份；
 * - 登录人只放内存，刷新后用 /auth/me 重新取。
 */

/** 老版本留在本机的键，启动时统一清掉（设置也搬去后端了） */
const LEGACY_KEYS = [
  'zsb.chat.sessions.v2',
  'zsb.chat.sessions.v1',
  'zsb.chat.active.v2',
  'zsb.chat.active.v1',
  'zsb.chat.settings.v1',
  'zsb.chat.settings.v0',
  'zsb.user',
  'chat.locale',
  'chat.theme',
]

export const defaultSettings: Settings = {
  theme: 'light',
  sendWithCtrlEnter: false,
  notifySound: true,
  sidebarCollapsed: false,
  profileName: '升本智选',
  avatar: '',
}

/** 院校字段以 data/provinces.ts 为准，老会话只做名称匹配回填，避免旧结构缺字段崩溃 */
const SCHOOL_BY_NAME = new Map<string, SchoolRef>(
  PROVINCES.flatMap((p) => p.schools).map((s) => [s.name, s]),
)

function readJSON<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key)
    if (!raw) return fallback
    return JSON.parse(raw) as T
  } catch {
    return fallback
  }
}

/**
 * 还原存档里的院校：优先沿用存档中的实时字段（含对口专业与分数），
 * 静态院校表只用来补齐缺字段，避免刷新后卡片退回旧的参考线版本。
 */
function pickSchool(raw: unknown): SchoolRef | null {
  if (!raw || typeof raw !== 'object') return null
  const r = raw as Partial<SchoolRef>
  if (typeof r.name !== 'string') return null
  const base = SCHOOL_BY_NAME.get(r.name)
  const majors = Array.isArray(r.majors)
    ? r.majors.filter(
        (m): m is SchoolMajor => !!m && typeof (m as SchoolMajor).name === 'string',
      )
    : base?.majors
  const line = Number(r.line) || base?.line || 0
  return {
    name: r.name,
    line,
    type: r.type ?? base?.type ?? '公办',
    reason: typeof r.reason === 'string' ? r.reason : undefined,
    majors,
  }
}

/** 旧会话里的成绩类建议（提分空间）已不再展示，统一剔除 */
function dropScoreAdvice(list: unknown): string[] {
  if (!Array.isArray(list)) return []
  return list.filter((x): x is string => typeof x === 'string' && !/提分|得分率/.test(x))
}

function migrateAnalysis(raw: unknown): Analysis | null {
  if (!raw || typeof raw !== 'object') return null
  const a = raw as Partial<Analysis>
  if (!Array.isArray(a.tiers)) return null
  const tiers = a.tiers
    .filter((t): t is NonNullable<typeof t> => !!t && typeof t === 'object')
    .map((t) => ({
      level: t.level,
      // 旧存档里的院校没有对口专业与真实录取分，展示出来会误导，统一剔除
      schools: Array.isArray(t.schools)
        ? t.schools
            .map(pickSchool)
            .filter((s): s is SchoolRef => s !== null && (s.majors?.length ?? 0) > 0)
        : [],
    }))
  const counts = {
    冲刺: Number(a.counts?.冲刺) || 0,
    稳妥: Number(a.counts?.稳妥) || 0,
    保底: Number(a.counts?.保底) || 0,
  }
  for (const t of tiers) {
    if (!(t.level in counts)) continue
    counts[t.level] =
      t.schools.length === 0 ? 0 : Math.max(counts[t.level], t.schools.length)
  }
  const allEmpty = tiers.every((t) => t.schools.length === 0)
  return {
    province: typeof a.province === 'string' ? a.province : '',
    major: typeof a.major === 'string' ? a.major : '',
    candidateType:
      a.candidateType === '退役士兵' || a.candidateType === '建档立卡' ? a.candidateType : '普通',
    total: Number(a.total) || 0,
    full: Number(a.full) || 0,
    rate: Number(a.rate) || 0,
    scaled: Number(a.scaled) || 0,
    tiers,
    counts,
    advice: allEmpty
      ? ['院校录取分数据已更新，请点「重新填写」再分析一次']
      : dropScoreAdvice(a.advice),
    bachelorMajors: Array.isArray(a.bachelorMajors) ? a.bachelorMajors : undefined,
    bachelorTotal: Number(a.bachelorTotal) || undefined,
  }
}

function migrateMessage(raw: unknown): ChatMessage | null {
  if (!raw || typeof raw !== 'object') return null
  const m = raw as Partial<ChatMessage>
  if (typeof m.id !== 'string' || (m.role !== 'user' && m.role !== 'assistant')) return null
  const msg: ChatMessage = {
    id: m.id,
    role: m.role,
    time: Number(m.time) || Date.now(),
  }
  if (typeof m.text === 'string') msg.text = m.text
  if (m.form && typeof m.form === 'object') {
    const f = m.form
    msg.form = {
      province: typeof f.province === 'string' ? f.province : '',
      major: typeof f.major === 'string' ? f.major : '',
      candidateType:
        f.candidateType === '退役士兵' || f.candidateType === '建档立卡' ? f.candidateType : '普通',
      subjects: Array.isArray(f.subjects)
        ? f.subjects
            .filter((s) => s && typeof s === 'object')
            .map((s) => ({
              id: typeof s.id === 'string' ? s.id : String(Math.random()),
              name: typeof s.name === 'string' ? s.name : '',
              score: typeof s.score === 'string' ? s.score : '',
              full: typeof s.full === 'string' ? s.full : '',
            }))
        : [],
      submittedAt: typeof f.submittedAt === 'number' ? f.submittedAt : undefined,
    }
  }
  if (m.analysis) {
    const analysis = migrateAnalysis(m.analysis)
    if (analysis) msg.analysis = analysis
  }
  if (!msg.text && !msg.form && !msg.analysis) return null
  return msg
}

/**
 * 取走本机残留的旧会话（上一次改版前存在 localStorage 的那份），
 * 供启动时一次性上传到后端；取完立即删键，避免继续占空间。
 */
export function takeLegacySessions(): Session[] {
  const out: Session[] = []
  for (const key of ['zsb.chat.sessions.v2', 'zsb.chat.sessions.v1']) {
    const raw = readJSON<unknown>(key, null)
    if (!Array.isArray(raw)) continue
    for (const item of raw) {
      if (!item || typeof item !== 'object') continue
      const s = item as Partial<Session>
      if (typeof s.id !== 'string') continue
      const messages = Array.isArray(s.messages)
        ? s.messages.map(migrateMessage).filter((m): m is ChatMessage => m !== null)
        : []
      if (!messages.length) continue
      out.push({
        id: s.id,
        title: typeof s.title === 'string' ? s.title : '新的院校分析',
        createdAt: Number(s.createdAt) || Date.now(),
        updatedAt: Number(s.updatedAt) || Date.now(),
        messages,
      })
    }
  }
  if (out.length) purgeLegacyKeys()
  return out
}

/** 清掉本机所有不再需要的键（注销、退出、启动时都会调） */
export function purgeLegacyKeys(): void {
  for (const key of LEGACY_KEYS) {
    try {
      localStorage.removeItem(key)
    } catch {
      /* ignore */
    }
  }
}
