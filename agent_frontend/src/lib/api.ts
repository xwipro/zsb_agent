import type { Analysis, ScoreForm, ScoreRank, ScoreRankPdf, Session, Settings } from '../types'
import { clientPasswordHash } from './password'

/**
 * 接口客户端。
 * 开发期走 vite 代理的 /api，部署时可用 VITE_API_BASE_URL 指向网关。
 * 每个请求带 Bearer token；token 固定 12 小时，后端不做续期，
 * 到期或登出后一律回 401，这里清登录态并通知外层跳登录页。
 */
const RAW_BASE = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim() ?? ''
const API_BASE = (RAW_BASE || '/api').replace(/\/+$/, '')
export const apiEnabled = true

/**
 * 静态资源（头像、一分一档截图/PDF）的根地址。
 * 后端库里只存 /upload/xxx 这种相对路径；前后端分域部署（nginx 只发页面、jar 独立端口）时
 * 相对路径会打到前端域名上变成 404，所以这里按后端地址补成绝对地址。
 * 可用 VITE_MEDIA_BASE_URL 单独指定，否则取 API 地址去掉结尾的 /api。
 */
const RAW_MEDIA = (import.meta.env.VITE_MEDIA_BASE_URL as string | undefined)?.trim() ?? ''
export const ASSET_BASE = (RAW_MEDIA || API_BASE.replace(/\/api$/, '')).replace(/\/+$/, '')

/** 递归把响应里的 /upload/... 换成绝对地址，组件里直接当 src / href 用 */
function absolutize<T>(value: T): T {
  if (typeof value === 'string') {
    return (value.startsWith('/upload/') && ASSET_BASE ? ASSET_BASE + value : value) as unknown as T
  }
  if (Array.isArray(value)) return value.map((item) => absolutize(item)) as unknown as T
  if (value && typeof value === 'object') {
    const out: Record<string, unknown> = {}
    for (const [key, item] of Object.entries(value as Record<string, unknown>)) out[key] = absolutize(item)
    return out as unknown as T
  }
  return value
}

const TOKEN_KEY = 'zsb.token'
export const AUTH_EXPIRED_EVENT = 'zsb:auth-expired'

const TIMEOUT = 20000

export interface AuthUser {
  id: number
  username: string
  displayName?: string
  /** 头像相对地址，例 /upload/u1-1798550000000.jpg；没设就是 null */
  avatar?: string | null
  /** 后端只回脱敏串，例 a***n@zsb.local */
  email?: string | null
}

/** 当前登录人只放内存，不落 localStorage：刷新后用 /auth/me 重新取 */
let currentUser: AuthUser | null = null

export function getToken(): string {
  try {
    return localStorage.getItem(TOKEN_KEY) ?? ''
  } catch {
    return ''
  }
}

export function getAuthUser(): AuthUser | null {
  return currentUser
}

export function setAuthUser(user: AuthUser | null): void {
  currentUser = user
}

function saveSession(token: string, user?: AuthUser) {
  try {
    localStorage.setItem(TOKEN_KEY, token)
  } catch {
    /* 隐私模式下写入失败，忽略 */
  }
  if (user) currentUser = user
}

export function clearSession() {
  try {
    localStorage.removeItem(TOKEN_KEY)
  } catch {
    /* ignore */
  }
  currentUser = null
}

export function isLoggedIn(): boolean {
  return getToken().length > 0
}

export class ApiError extends Error {
  status: number
  code: string
  /** 登录限流时后端给的剩余锁定秒数 */
  retryAfter?: number

  constructor(message: string, status = 0, code = 'network_error', retryAfter?: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.retryAfter = retryAfter
  }
}

interface Envelope<T> {
  code?: number | string
  message?: string
  retryAfter?: number
  data?: T
}

interface RequestOptions extends RequestInit {
  /** 登录、找回密码这类接口不带 token，也不因 401 跳登录 */
  skipAuth?: boolean
  /** 单独指定超时毫秒数，默认 20 秒；AI 分析要更久 */
  timeoutMs?: number
}

async function request<T>(path: string, init: RequestOptions = {}): Promise<T> {
  const { skipAuth = false, headers, timeoutMs, ...rest } = init
  const controller = new AbortController()
  const timer = window.setTimeout(() => controller.abort(), timeoutMs ?? TIMEOUT)

  const token = getToken()
  const isForm = typeof FormData !== 'undefined' && rest.body instanceof FormData
  const finalHeaders: Record<string, string> = isForm
    ? { Accept: 'application/json', ...((headers as Record<string, string> | undefined) ?? {}) }
    : {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        ...((headers as Record<string, string> | undefined) ?? {}),
      }
  if (!skipAuth && token) finalHeaders.Authorization = `Bearer ${token}`

  try {
    const res = await fetch(`${API_BASE}${path}`, {
      ...rest,
      signal: controller.signal,
      headers: finalHeaders,
    })

    const payload = (await res.json().catch(() => null)) as Envelope<T> | null

    if (res.status === 401) {
      if (!skipAuth) {
        clearSession()
        window.dispatchEvent(new Event(AUTH_EXPIRED_EVENT))
      }
      throw new ApiError(payload?.message ?? '登录已失效，请重新登录', 401, 'unauthorized')
    }

    if (!res.ok) {
      throw new ApiError(
        payload?.message ?? `HTTP ${res.status}`,
        res.status,
        'http_error',
        payload?.retryAfter,
      )
    }
    if (!payload) {
      throw new ApiError('响应不是合法 JSON', res.status, 'bad_json')
    }
    // 兼容 { code, message, data } 包裹与直接返回对象两种风格
    if (payload.data !== undefined) return absolutize(payload.data)
    return absolutize(payload as unknown as T)
  } catch (err) {
    if (err instanceof ApiError) throw err
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('请求超时', 0, 'timeout')
    }
    throw new ApiError(err instanceof Error ? err.message : '网络异常', 0)
  } finally {
    window.clearTimeout(timer)
  }
}

/* ------------------------------ 鉴权 ------------------------------ */

export interface LoginResult {
  token: string
  expiresIn: number
  user: AuthUser
}

export async function login(username: string, password: string): Promise<LoginResult> {
  // 字段名就叫 password，值是浏览器算好的散列，明文不出浏览器
  const hashed = await clientPasswordHash(password)
  return request<LoginResult>('/auth/login', {
    method: 'POST',
    skipAuth: true,
    body: JSON.stringify({ username, password: hashed }),
  }).then((res) => {
    saveSession(res.token, res.user)
    return res
  })
}

export function logout(): Promise<{ ok: boolean }> {
  return request<{ ok: boolean }>('/auth/logout', { method: 'POST' }).catch(() => ({
    ok: true,
  }))
}

export function fetchMe(): Promise<{ user: AuthUser }> {
  return request<{ user: AuthUser }>('/auth/me')
}

export interface ForgotResult {
  sent: boolean
  channel: string
  /** 打码后的收件邮箱，例：a***@qq.com */
  email?: string
  /** 验证码有效期，秒 */
  expireSeconds: number
  /** 下次可重发还需等多少秒 */
  retryAfter: number
  message?: string
  devCode?: string
}

/** 验证码发到该账号绑定的邮箱；签名里只认邮箱，不认账号 */
export function forgotPassword(email: string): Promise<ForgotResult> {
  return request<ForgotResult>('/auth/forgot-password', {
    method: 'POST',
    skipAuth: true,
    body: JSON.stringify({ email }),
    timeoutMs: 25000,
  })
}

export async function resetPassword(
  email: string,
  code: string,
  newPassword: string,
): Promise<{ ok: boolean; message: string }> {
  const hashed = await clientPasswordHash(newPassword)
  return request<{ ok: boolean; message: string }>('/auth/reset-password', {
    method: 'POST',
    skipAuth: true,
    body: JSON.stringify({ email, code, newPassword: hashed }),
  })
}

/** 登录后绑定/换绑邮箱，找回密码要用它收验证码 */
export function bindEmail(email: string): Promise<{ ok: boolean; email: string }> {
  return request<{ ok: boolean; email: string }>('/auth/email', {
    method: 'PUT',
    body: JSON.stringify({ email }),
  })
}

/** 登录后改昵称：写 app_user.display_name，换设备登录带得走 */
export function updateProfile(displayName: string): Promise<{ ok: boolean; displayName: string }> {
  return request<{ ok: boolean; displayName: string }>('/auth/profile', {
    method: 'PUT',
    body: JSON.stringify({ displayName }),
  })
}

/** 登录后换头像：图片文件落到后端 upload 目录，库里只存路径 */
export function uploadAvatar(image: Blob): Promise<{ ok: boolean; avatar: string }> {
  const form = new FormData()
  const ext = image.type === 'image/png' ? 'png' : image.type === 'image/webp' ? 'webp' : 'jpg'
  form.append('file', image, `avatar.${ext}`)
  return request<{ ok: boolean; avatar: string }>('/auth/avatar', {
    method: 'POST',
    body: form,
    timeoutMs: 25000,
  })
}

/* ------------------------------ 业务 ------------------------------ */

/* ------------------------------ 历史对话（存后端） ------------------------------ */

/** 会话与消息全部在后端库里，这里只做搬运 */
export function getHistory(): Promise<Session[]> {
  return request<Session[]>('/history/sessions')
}

export function saveHistorySession(session: Session): Promise<{ ok: boolean }> {
  return request<{ ok: boolean }>(`/history/sessions/${encodeURIComponent(session.id)}`, {
    method: 'PUT',
    body: JSON.stringify({
      id: session.id,
      title: session.title,
      createdAt: session.createdAt,
      updatedAt: session.updatedAt,
      messages: session.messages,
    }),
    timeoutMs: 15000,
  })
}

export function deleteHistorySession(id: string): Promise<{ ok: boolean }> {
  return request<{ ok: boolean }>(`/history/sessions/${encodeURIComponent(id)}`, {
    method: 'DELETE',
  })
}

/* ------------------------------ 账号设置（存后端） ------------------------------ */

/** 库里没有这份设置时返回 null（initialized=false），由页面决定是否写入默认值 */
export async function getSettings(): Promise<Partial<Settings> | null> {
  const res = await request<{ initialized: boolean; settings: Partial<Settings> | null }>('/settings')
  return res?.initialized ? res.settings ?? null : null
}

/** 昵称、头像归账号资料（app_user），设置里只留主题、提示音这些界面偏好 */
export function saveSettings(settings: Settings): Promise<{ ok: boolean }> {
  const { profileName, avatar, ...prefs } = settings
  void profileName
  void avatar
  return request<{ ok: boolean }>('/settings', {
    method: 'PUT',
    body: JSON.stringify(prefs),
    timeoutMs: 12000,
  })
}

export function deleteSettings(): Promise<{ ok: boolean }> {
  return request<{ ok: boolean }>('/settings', { method: 'DELETE' }).catch(() => ({ ok: false }))
}

export interface ChatStreamInput {
  sessionId: string
  message: string
  province?: string
  city?: string
  lat?: number
  lng?: number
}

/** 经纬度 → 市州（后端离线换算） */
export interface Here {
  province: string
  city: string
  distanceKm?: number
  lat?: number
  lng?: number
}

export function resolveLocation(lat: number, lng: number): Promise<Here> {
  return request<Here>(`/location?lat=${lat}&lng=${lng}`)
}

/** 会话标题：后端把第一句话总结成短语，失败/超时返回空串，由调用方保留原标题 */
export async function suggestTitle(message: string, province?: string): Promise<string> {
  try {
    const res = await request<{ title?: string }>('/chat/title', {
      method: 'POST',
      body: JSON.stringify({ message, province }),
      timeoutMs: 20_000,
    })
    return (res.title ?? '').trim()
  } catch {
    return ''
  }
}

/**
 * 流式问答：逐字回调，返回完整文本。
 * 服务端每帧是 {d: "片段"}，末尾一帧 {done: true}。
 */
export async function streamChat(
  input: ChatStreamInput,
  onDelta: (text: string) => void,
  signal?: AbortSignal,
): Promise<string> {
  const token = getToken()
  // 注意：不要带 Accept: text/event-stream —— 内置浏览器会把这请求整个挂住，实测 12s 读到 0 字节；
  // 去掉后同一请求首帧 0ms、正常逐帧到达。SseEmitter 也不依赖这个请求头。
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
  }
  if (token) headers.Authorization = `Bearer ${token}`

  let res: Response
  try {
    res = await fetch(`${API_BASE}/chat/stream`, {
      method: 'POST',
      headers,
      body: JSON.stringify(input),
      signal: signal ?? AbortSignal.timeout(120_000),
    })
  } catch (err) {
    throw new ApiError(err instanceof Error ? err.message : '网络异常', 0)
  }

  if (res.status === 401) {
    clearSession()
    window.dispatchEvent(new Event(AUTH_EXPIRED_EVENT))
    throw new ApiError('登录已失效，请重新登录', 401, 'unauthorized')
  }
  if (!res.ok || !res.body) {
    throw new ApiError(`HTTP ${res.status}`, res.status)
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let full = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    const chunks = buffer.split('\n\n')
    buffer = chunks.pop() ?? ''
    for (const chunk of chunks) {
      const line = chunk.split('\n').find((l) => l.startsWith('data:'))
      if (!line) continue
      const payload = line.slice(5).trim()
      if (!payload) continue
      try {
        const frame = JSON.parse(payload) as { d?: string; done?: boolean }
        if (frame.d) {
          full += frame.d
          onDelta(frame.d)
        }
      } catch {
        /* 非 JSON 帧忽略 */
      }
    }
  }
  return full
}

export interface AnalysisRequest {
  province: string
  major: string
  candidateType: string
  subjects: Array<{ name: string; score: number; full: number }>
}

/** 院校分析：按省份 + 分数算梯队 */
export function postAnalysis(form: ScoreForm): Promise<Analysis> {
  const subjects = form.subjects
    .map((s) => ({
      name: s.name,
      score: Number(s.score),
      full: Number(s.full),
    }))
    .filter((s) => Number.isFinite(s.score) && Number.isFinite(s.full) && s.full > 0)

  const body: AnalysisRequest = {
    province: form.province,
    major: form.major,
    candidateType: form.candidateType ?? '普通',
    subjects,
  }

  return request<Analysis>('/analysis', {
    method: 'POST',
    body: JSON.stringify(body),
    // 分析要过一遍模型（院校多时实测 150 秒左右），模型侧重试叠满会更久，
    // 所以给到 5 分钟；真失败就退回按分数线的规则分档，不再退回演示数据
    timeoutMs: 300000,
  })
}

export interface SubjectOption {
  name: string
  full: string
}

export interface SubjectPlan {
  /** 科类：理工考高等数学，文史考大学语文 */
  category: string
  subjects: SubjectOption[]
}

export interface ProvinceOption {
  name: string
  short?: string
}

/** 省份列表（只有名字；科目等选完专业再取） */
export function getProvinces(): Promise<ProvinceOption[]> {
  return request<ProvinceOption[]>('/provinces')
}

/** 选定专业后取它对应的科类与考试科目 */
export function getSubjects(major: string): Promise<SubjectPlan> {
  return request<SubjectPlan>(`/subjects?major=${encodeURIComponent(major)}`)
}

export interface MajorOption {
  group: string
  /** 该大类对应的科类：理工 / 文史 */
  category?: string
  majors: string[]
}

/** 按省份取专科专业目录 */
export function getMajors(province: string): Promise<MajorOption[]> {
  return request<MajorOption[]>(`/majors?province=${encodeURIComponent(province)}`)
}

export interface BachelorMappingResult {
  major: string
  total: number
  groups: Array<{
    cutCategory: string
    examSubjects?: string
    bachelor: Array<{ code?: string; name: string }>
  }>
}

/* ------------------------------ 一分一档 ------------------------------ */

/**
 * 一分一档入口：给省份（或经纬度）就返回该省考试院当年的官方公告地址。
 * 年份可以不传，后端给最新一年；官方没发那一年会自动降级并在 note 里说明。
 */
export function getScoreRank(input: {
  province?: string
  year?: number
  lat?: number
  lng?: number
} = {}): Promise<ScoreRank> {
  const q = new URLSearchParams()
  if (input.province) q.set('province', input.province)
  if (input.year) q.set('year', String(input.year))
  if (input.lat != null && input.lng != null) {
    q.set('lat', String(input.lat))
    q.set('lng', String(input.lng))
  }
  const qs = q.toString()
  return request<ScoreRank>(`/score-rank${qs ? `?${qs}` : ''}`)
}

/**
 * 取这一年的分段统计表 PDF 和图（后端没整理过会现场抓官方公告再拼一份，首次可能要等几十秒）。
 * 成功返回 url（同源 /upload/...）和 images；失败 url 为 null、note 里是原因。
 */
export function getScoreRankPdf(input: {
  province?: string
  year?: number
  lat?: number
  lng?: number
}): Promise<ScoreRankPdf> {
  const q = new URLSearchParams()
  if (input.province) q.set('province', input.province)
  if (input.year) q.set('year', String(input.year))
  if (input.lat != null && input.lng != null) {
    q.set('lat', String(input.lat))
    q.set('lng', String(input.lng))
  }
  return request<ScoreRankPdf>(`/score-rank/pdf?${q.toString()}`, { timeoutMs: 180000 })
}

/** 专科专业 → 可报考的本科专业（省考试院对照目录） */
export function getBachelorMajors(major: string, province?: string): Promise<BachelorMappingResult> {
  const q = new URLSearchParams({ major })
  if (province) q.set('province', province)
  return request<BachelorMappingResult>(`/majors/bachelor?${q.toString()}`)
}

