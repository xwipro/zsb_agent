import { useEffect, useRef, useState } from 'react'
import type { Analysis, ChatMessage, RankCard, ScoreForm, Session, Settings } from './types'
import { analyzeForm, uid } from './lib/analyze'
import {
  apiEnabled,
  deleteHistorySession,
  deleteSettings,
  fetchMe,
  getHistory,
  getScoreRank,
  getScoreRankPdf,
  getSettings,
  getToken,
  postAnalysis,
  resolveLocation,
  saveHistorySession,
  saveSettings,
  setAuthUser,
  streamChat,
  suggestTitle,
} from './lib/api'
import {
  AUTH_EXPIRED_EVENT,
  clearSession,
  getAuthUser,
  isLoggedIn,
  logout,
} from './lib/api'
import type { AuthUser } from './lib/api'
import LoginPage from './components/LoginPage'
import { loadCatalog } from './lib/catalog'
import {
  defaultSettings,
  purgeLegacyKeys,
  takeLegacySessions,
} from './lib/storage'
import { shortName } from './data/provinces'
import Sidebar from './components/Sidebar'
import MessageItem from './components/MessageItem'
import Composer from './components/Composer'
import SettingsDialog from './components/SettingsDialog'
import ConfirmDialog from './components/ConfirmDialog'
import { IconPanel, IconPin, IconSpark } from './components/Icons'
import './styles/app.css'

/** 未命名会话的默认标题；发过第一句话后由后端总结替换 */
const DEFAULT_TITLE = '新的院校分析'

/** 问到这几个词，就在回答下面挂一分一档的 PDF 卡片 */
const RANK_TALK = /一分一档|一分一段|分段统计|位次表/

/**
 * 一分一档的回答里不该再出现网址（卡片上已经有「官方公告」入口）。
 * 模型偶尔还是会报地址，这里兜底把网址连同「官方公告地址」这类标签一起抹掉。
 */
function stripRankLinks(raw: string): string {
  let out = raw.replace(/https?:\/\/[^\s，。；、）)】"']+/g, '')
  out = out.replace(/[（(【[]?\s*官方公告\s*[:：]?\s*/g, '')
  out = out.replace(/[（(【[]?\s*(官方)?(公告)?(地址|链接|网站|官网)\s*[:：]?\s*/g, '')
  out = out.replace(/[（(]\s*[)）]/g, '')
  out = out.replace(/[，、；]\s*([，。；])/g, '$1')
  out = out.replace(/([，。；、])\s+/g, '$1')
  out = out.replace(/\s+([，。；、])/g, '$1')
  out = out.replace(/\s{2,}/g, ' ')
  out = out.replace(/^[\s，。；、]+/, '')
  return out.trim()
}

const GREETING =
  '你好，我是升本智选，专注专升本院校分析。\n\n先把下面这张表填一下：报考省份 + 各科分数。我会按 450 分制折算，帮你分出「冲刺 / 稳妥 / 保底」三档院校，并给出志愿填报顺序建议。'

/**
 * 存库前把卡片的「加载中」临时状态落成 idle：不然刷新后读回来的就是 loading，
 * 前端只能一直转圈，永远不知道那次请求到底完了没有。
 */
function forStore(s: Session): Session {
  return {
    ...s,
    messages: s.messages.map((m) =>
      m.rank && m.rank.pdfState === 'loading' ? { ...m, rank: { ...m.rank, pdfState: 'idle' as const } } : m,
    ),
  }
}

let audioCtx: AudioContext | null = null

/** 回复完成提示音：短促两段音，不依赖音频文件 */
function chime() {
  try {
    const Ctor =
      window.AudioContext ??
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
    if (!Ctor) return
    audioCtx ??= new Ctor()
    const ctx = audioCtx
    if (ctx.state === 'suspended') void ctx.resume()
    const t = ctx.currentTime
    const osc = ctx.createOscillator()
    const gain = ctx.createGain()
    osc.type = 'sine'
    osc.frequency.setValueAtTime(784, t)
    osc.frequency.exponentialRampToValueAtTime(1175, t + 0.08)
    gain.gain.setValueAtTime(0.0001, t)
    gain.gain.exponentialRampToValueAtTime(0.05, t + 0.02)
    gain.gain.exponentialRampToValueAtTime(0.0001, t + 0.22)
    osc.connect(gain).connect(ctx.destination)
    osc.start(t)
    osc.stop(t + 0.24)
  } catch {
    /* 浏览器不支持 WebAudio 时静默跳过 */
  }
}

function formMessage(): ChatMessage {
  return {
    id: uid('m'),
    role: 'assistant',
    time: Date.now(),
    form: {
      province: '',
      major: '',
      candidateType: '普通',
      // 科目由所选省份的科目库下发，未选省份时为空
      subjects: [],
    },
  }
}

function greetingMessage(): ChatMessage {
  return { id: uid('m'), role: 'assistant', time: Date.now(), text: GREETING }
}

function makeSession(): Session {
  const now = Date.now()
  return {
    id: uid('s'),
    title: DEFAULT_TITLE,
    createdAt: now,
    updatedAt: now,
    messages: [greetingMessage(), formMessage()],
  }
}

/** 老版本留在浏览器里的对话，登录后一次性搬到后端，搬完本机就删 */
async function uploadLegacy(list: Session[]) {
  for (const s of list) {
    await saveHistorySession(s).catch(() => undefined)
  }
}

function buildReply(text: string, session: Session): string {
  const analysis = [...session.messages].reverse().find((m) => m.analysis)?.analysis

  if (/跨省|外省|异地|外省报考/.test(text)) {
    return '专升本一般以省内为单位组织，跨省报考通常不被接受。\n\n- 考试科目、分值结构、招生计划由各省自行确定\n- 多数省份要求考生具备本省高职（专科）学籍，或符合户籍等附加条件\n- 少数省份有跨省试点或对口招生，但需以当年报名公告为准\n\n建议先确认自己学籍所在省，再按该省的科目结构准备，避免复习方向错位。'
  }

  if (/提分|怎么学|复习|备考|薄弱/.test(text)) {
    return '按优先级来排，提分效率通常是：词汇阅读 > 专业综合 > 语文/数学刷题。\n\n- 英语：每天固定 40 分钟单词 + 1 篇阅读精读，先保证基础分不丢\n- 专业综合：对照省里公布的考试大纲逐条核对考点，先把大纲内的高频章节做透\n- 计算类科目：按题型整理错题，2 天回滚一次，避免同类题反复错\n- 每周做一套完整真题，严格计时，训练时间分配'
  }

  if (/什么时候|几月|多久|时间安排|报名时间|考试时间|流程/.test(text)) {
    return '一般流程是这样：\n\n- 报名：多数省份在毕业当年 1～3 月，网上报名 + 资格审核\n- 考试：集中在 3～4 月，个别省份排到 5 月\n- 录取与调剂：5～6 月，随后是征集志愿\n- 入学：9 月随本科新生一起报到\n\n各省时间差得比较多，报名窗口通常只开几天，别等公告出来才动手准备。'
  }

  if (/条件|资格|要求|能不能报|应届|往届|挂科|处分/.test(text)) {
    return '各省细节不同，通用门槛是这几条：\n\n- 应届全日制高职（专科）毕业生，多数省份要求学籍在本省\n- 在校期间没有记过及以上处分，部分省份还查考试作弊记录\n- 部分省份对英语、计算机等级证或专业课成绩有附加要求\n- 少数省份允许往届生、退役士兵报考，规则单独列出\n\n先确认两件事：学籍在哪个省、是不是应届，这两条基本决定你能报不能报。'
  }

  if (/考什么|考哪些|科目|考几门|考试内容|大纲/.test(text)) {
    return '科目由各省自己定，一般 2～4 门，分公共课和专业课两块：\n\n- 公共课：英语几乎必考，另一门多是计算机基础，部分省份考语文或高等数学\n- 专业课：按你报考的本科专业考，通常是一门综合卷\n- 满分各省不同，多数在 300～450 分之间\n\n先找到本省当年的考试大纲，科目、题型、分值都在里面，按大纲复习不会跑偏。'
  }

  if (/毕业证|学历|学位|含金量|第一学历|认可/.test(text)) {
    return '专升本读的是全日制本科，和普通本科同一层次：\n\n- 毕业证会注明「专科起点本科」，学位证与普通本科一致\n- 第一学历按本科算，考研、考公、考编都不受影响\n- 学制 2 年（部分专业 3 年），从本科三年级读起\n- 少数单位招聘会区分，但主流升学和就业路径没有差别'
  }

  if (/民办|公办|独立学院|学费/.test(text)) {
    const head = analysis
      ? analysis.counts['冲刺'] > 0
        ? `按你 ${analysis.scaled} 分的折算分，冲刺档还有 ${analysis.counts['冲刺']} 所可以试：公办放前两个志愿冲一冲，后面用民办兜住。\n\n`
        : `按你 ${analysis.scaled} 分的折算分，冲刺档已经没有可试的院校，公办的把握很小，重心建议放在稳妥与保底。\n\n`
      : ''
    return (
      head +
      '公办与民办都是全日制本科学历，但成本和竞争强度差别明显。\n\n- 公办：学费低、社会认可度高，参考线通常高出民办 60～100 分\n- 民办：学费较高，录取线更低，招生计划量通常更大，适合求稳\n- 独立学院转设院校介于两者之间，报考前留意其办学性质与专业实力\n\n如果分数处在公办边缘，常见策略是「公办冲一档 + 民办保一档」，避免滑档。'
    )
  }

  if (!analysis) {
    return '想给你更准确的判断，需要先有一份成绩。请在上面的表格里选好报考省份、填上各科分数，然后点「开始分析」。\n\n也可以直接问我：跨省报考规则、专业课怎么提分、公办与民办怎么选。'
  }

  return `按你填的 ${analysis.province} 数据：总分 ${analysis.total} / ${analysis.full}，折算 450 分制约 ${analysis.scaled} 分，得分率 ${Math.round(analysis.rate * 100)}%。\n\n- 冲刺档适合放在志愿前段，但要接受一定落榜风险\n- 稳妥档是你最可能被录取的区间，建议放 2 个专业志愿\n- 保底档至少留 1 个，防止整体滑档\n\n还想深入哪一块？比如某所院校的专业课考纲、跨专业报考限制，或者具体到志愿表的先后顺序。`
}

/** 设置表只存界面偏好；昵称/头像归 app_user，序列化和入库时都剔掉 */
function prefsOf(settings: Settings): Omit<Settings, 'profileName' | 'avatar'> {
  const { profileName, avatar, ...prefs } = settings
  void profileName
  void avatar
  return prefs
}

export default function App() {
  const [sessions, setSessions] = useState<Session[]>([])
  const [activeId, setActiveId] = useState<string>('')
  // 设置跟账号走：没登录就是空壳，登录后才从库里读，库里没有才写默认值
  const [settings, setSettings] = useState<Settings>(defaultSettings)
  const [settingsReady, setSettingsReady] = useState(false)
  const [authed, setAuthed] = useState<boolean>(() => isLoggedIn())
  const [authUser, setLocalAuthUser] = useState<AuthUser | null>(() => getAuthUser())
  // 有 token 时先等 /auth/me 回来，避免登录页闪一下
  const [booting, setBooting] = useState<boolean>(() => isLoggedIn())
  // 历史对话是否已经从后端拉过，没拉完不渲染空会话
  const [historyReady, setHistoryReady] = useState(false)
  const [authNotice, setAuthNotice] = useState('')
  const [input, setInput] = useState('')
  const [thinking, setThinking] = useState(false)
  // 已经收到第一段文字后就不再显示"正在输入"的气泡
  const [awaiting, setAwaiting] = useState(false)
  // 等待气泡的文案：聊天说“正在整理”，提表说“正在比对院校线”
  const [thinkingKind, setThinkingKind] = useState<'chat' | 'form'>('chat')
  // 等待秒数：模型排队时让用户看到还在走，而不是一个死气泡
  const [waited, setWaited] = useState(0)
  // 浏览器定位 → 后端换算出的市州，问答时带给模型；拿不到就退回默认省份，顶栏不留空白
  const [place, setPlace] = useState<{ province: string; city: string; lat?: number; lng?: number } | null>({
    province: '四川省',
    city: '',
  })
  const [settingsOpen, setSettingsOpen] = useState(false)
  const [sidebarOpen, setSidebarOpen] = useState(false)
  // 待删除的对话：先弹确认，确认后才真删
  const [pendingDelete, setPendingDelete] = useState<{ id: string; title: string } | null>(null)
  const [toast, setToast] = useState('')

  const scrollRef = useRef<HTMLDivElement>(null)
  const timerRef = useRef<number | null>(null)
  const toastRef = useRef<number | null>(null)
  const scrollTopRef = useRef(false)
  const settingsRef = useRef(settings)
  // 库里那份设置的序列化值，用来判断这次变化是不是真的改了
  const savedSettingsRef = useRef('')
  // 每个会话只请一次标题，失败也不重复打扰模型
  const titledRef = useRef<Set<string>>(new Set())
  // 一分一档卡片补挂记录：同一次打开里同一条回答只重试一次，失败也不再循环
  const rankRetryRef = useRef<{ sid: string; ids: Set<string> }>({ sid: '', ids: new Set() })

  const active = sessions.find((s) => s.id === activeId) ?? sessions[0]
  const hasUserMessage = (active?.messages ?? []).some((m) => m.role === 'user')

  useEffect(() => {
    settingsRef.current = settings
  }, [settings])

  // 启动：清掉老版本留在本机的对话/登录人，有 token 就换回当前用户
  useEffect(() => {
    const legacy = takeLegacySessions()
    if (legacy.length) void uploadLegacy(legacy)
    purgeLegacyKeys()
    if (!getToken()) {
      setBooting(false)
      return
    }
    let cancelled = false
    void fetchMe()
      .then(({ user }) => {
        if (cancelled) return
        setAuthUser(user)
        setLocalAuthUser(user)
        setAuthed(true)
      })
      .catch(() => {
        if (!cancelled) setAuthed(false)
      })
      .finally(() => {
        if (!cancelled) setBooting(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  // 登录后：历史对话从后端读，一条都没有才建个新的
  useEffect(() => {
    if (!authed) {
      setHistoryReady(false)
      return
    }
    let cancelled = false
    void getHistory()
      .then((list) => {
        if (cancelled) return
        if (list.length) {
          setSessions(list)
          setActiveId((cur) => (list.some((s) => s.id === cur) ? cur : list[0].id))
        } else {
          const fresh = makeSession()
          setSessions([fresh])
          setActiveId(fresh.id)
          void saveHistorySession(fresh).catch(() => undefined)
        }
      })
      .catch(() => {
        if (cancelled) return
        const fresh = makeSession()
        setSessions([fresh])
        setActiveId(fresh.id)
      })
      .finally(() => {
        if (!cancelled) setHistoryReady(true)
      })
    return () => {
      cancelled = true
    }
  }, [authed])

  /** 当前会话变动后整体存一次后端；流式输出期间靠 900ms 防抖收敛 */
  useEffect(() => {
    if (!authed || !active || !historyReady) return
    const timer = window.setTimeout(() => {
      void saveHistorySession(forStore(active)).catch(() => undefined)
    }, 900)
    return () => window.clearTimeout(timer)
  }, [active, authed, historyReady])

  /**
   * 老对话里存的回答没有卡片数据（那会儿还没落库），刷新后图就没了；
   * 还有一种是卡片停在了「加载中 / 没取到」，刷新后也不该一直转圈。
   * 读到这种回答就按上一条用户问句补挂一次，补完就有 rank 了。
   * 一次只补一条，避免一屏里同时打一串请求；同一次打开里同一条消息只重试一次，失败也不再循环。
   */
  useEffect(() => {
    if (!authed || !active) return
    if (rankRetryRef.current.sid !== active.id) {
      rankRetryRef.current = { sid: active.id, ids: new Set<string>() }
    }
    const msgs = active.messages
    for (let i = 0; i < msgs.length; i += 1) {
      const m = msgs[i]
      if (m.role !== 'assistant') continue
      const st = m.rank?.pdfState
      const stuck = m.rank ? st !== 'ready' || !(m.rank.sections?.length) : RANK_TALK.test(m.text ?? '')
      if (!stuck) continue
      if (rankRetryRef.current.ids.has(m.id)) continue
      rankRetryRef.current.ids.add(m.id)
      let asked = ''
      for (let k = i - 1; k >= 0; k -= 1) {
        if (msgs[k].role === 'user') {
          asked = msgs[k].text ?? ''
          break
        }
      }
      void attachRankCard(active.id, m.id, asked)
      return
    }
  }, [authed, active])

  // 登录后从库里读这份账号设置；库里没有才按默认值初始化一次，没登录不碰
  useEffect(() => {
    if (!authed) {
      setSettingsReady(false)
      setSettings((prev) => ({ ...defaultSettings, theme: prev.theme }))
      return
    }
    let cancelled = false
    void getSettings()
      .then((saved) => {
        if (cancelled) return
        const next = saved ? { ...defaultSettings, ...saved } : defaultSettings
        // 记下库里那份（只算界面偏好，昵称头像不算），改都没改就不用再写一次
        savedSettingsRef.current = JSON.stringify(prefsOf(next))
        setSettings(next)
        if (!saved) void saveSettings(next).catch(() => undefined) // 库里没有才初始化
      })
      .catch(() => undefined)
      .finally(() => {
        if (!cancelled) setSettingsReady(true)
      })
    return () => {
      cancelled = true
    }
  }, [authed])

  // 昵称/头像以账号资料（app_user）为准，设置里这份只是渲染用的镜像，不进设置表
  useEffect(() => {
    if (!authUser) return
    const name = authUser.displayName || authUser.username
    const avatar = authUser.avatar || ''
    setSettings((prev) => (prev.profileName === name && prev.avatar === avatar ? prev : { ...prev, profileName: name, avatar }))
  }, [authUser])

  // 主题落到 <html data-theme>，登录页也跟着当前本地记住的这份走
  useEffect(() => {
    document.documentElement.dataset.theme = settings.theme === 'dark' ? 'dark' : 'light'
  }, [settings.theme])

  /** 改设置后防抖存库；读还没完成、或者跟库里那份一样，都不写 */
  useEffect(() => {
    if (!authed || !settingsReady) return
    const json = JSON.stringify(prefsOf(settings))
    if (json === savedSettingsRef.current) return
    const timer = window.setTimeout(() => {
      savedSettingsRef.current = json
      void saveSettings(settings).catch(() => undefined)
    }, 600)
    return () => window.clearTimeout(timer)
  }, [settings, authed, settingsReady])

  // 登录后拉一次省份 / 专业目录，下拉只显示后端初始化的数据
  useEffect(() => {
    if (authed) loadCatalog()
  }, [authed])

  // 登录后拿一次定位：浏览器给经纬度，后端换算成市州；拒绝授权就按省份默认走
  useEffect(() => {
    if (!authed || !('geolocation' in navigator)) return
    let cancelled = false
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        void resolveLocation(pos.coords.latitude, pos.coords.longitude)
          .then((here) => {
            if (cancelled || !here?.province) return
            setPlace({
              province: here.province,
              city: here.city,
              lat: pos.coords.latitude,
              lng: pos.coords.longitude,
            })
          })
          .catch(() => {
            /* 定位接口失败就用默认省份，不打扰用户 */
          })
      },
      () => {
        /* 用户拒绝授权，走默认 */
      },
      { enableHighAccuracy: false, timeout: 8000, maximumAge: 600000 },
    )
    return () => {
      cancelled = true
    }
  }, [authed])

  useEffect(() => {
    if (!awaiting) {
      setWaited(0)
      return
    }
    const t = window.setInterval(() => setWaited((v) => v + 1), 1000)
    return () => window.clearInterval(t)
  }, [awaiting])

  // 接口返回 401：token 已失效，直接退回登录页
  useEffect(() => {
    function onExpired() {
      setAuthed(false)
      setAuthUser(null)
      setSettingsOpen(false)
      setAuthNotice('登录已过期，请重新登录')
    }
    window.addEventListener(AUTH_EXPIRED_EVENT, onExpired)
    return () => window.removeEventListener(AUTH_EXPIRED_EVENT, onExpired)
  }, [])

  useEffect(() => {
    const el = scrollRef.current
    if (!el) return
    // 还没有用户消息：停在顶部，让开场白与填表卡片完整可见
    if (!hasUserMessage || scrollTopRef.current) {
      scrollTopRef.current = false
      el.scrollTo({ top: 0, behavior: 'auto' })
      return
    }
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
  }, [activeId, hasUserMessage, active?.messages.length, thinking])

  useEffect(
    () => () => {
      if (timerRef.current) window.clearTimeout(timerRef.current)
      if (toastRef.current) window.clearTimeout(toastRef.current)
    },
    [],
  )

  function flash(msg: string) {
    setToast(msg)
    if (toastRef.current) window.clearTimeout(toastRef.current)
    toastRef.current = window.setTimeout(() => setToast(''), 2000)
  }

  function updateSession(id: string, updater: (s: Session) => Session) {
    setSessions((prev) => prev.map((s) => (s.id === id ? { ...updater(s), updatedAt: Date.now() } : s)))
  }

  function appendMessage(id: string, msg: ChatMessage) {
    updateSession(id, (s) => ({ ...s, messages: [...s.messages, msg] }))
  }

  /**
   * 流式回答：先等模型吐出第一段，再把这条消息插进对话，之后逐段追加。
   * 联网与定位都在后端做，这里只把 city / province 一起送过去。
   */
  function reply(sessionId: string, text: string) {
    if (timerRef.current) window.clearTimeout(timerRef.current)
    setThinking(true)
    setThinkingKind('chat')
    setAwaiting(true)

    const session = sessions.find((s) => s.id === sessionId)
    const local = session ? buildReply(text, session) : ''
    const assistantId = uid('m')
    let acc = ''
    let started = false

    const finish = () => {
      setThinking(false)
      setAwaiting(false)
      if (settingsRef.current.notifySound) chime()
    }

    const push = (delta: string) => {
      acc += delta
      if (!started) {
        started = true
        setAwaiting(false)
        appendMessage(sessionId, {
          id: assistantId,
          role: 'assistant',
          time: Date.now(),
          text: acc,
        })
        return
      }
      updateSession(sessionId, (s) => ({
        ...s,
        messages: s.messages.map((m) => (m.id === assistantId ? { ...m, text: acc } : m)),
      }))
      const el = scrollRef.current
      if (el) el.scrollTop = el.scrollHeight
    }

    if (!apiEnabled || !session) {
      timerRef.current = window.setTimeout(() => {
        appendMessage(sessionId, { id: assistantId, role: 'assistant', time: Date.now(), text: local })
        finish()
      }, 600)
      return
    }

    void (async () => {
      try {
        const full = await streamChat(
          {
            sessionId,
            message: text,
            ...(place ? { province: place.province, city: place.city, lat: place.lat, lng: place.lng } : {}),
          },
          push,
        )
        if (!full.trim() && !started) {
          appendMessage(sessionId, { id: assistantId, role: 'assistant', time: Date.now(), text: local })
        }
        // 问到一分一档就顺手把官方分段表挂到这条回答下面（预览不够再点「查看全部」）
        if (RANK_TALK.test(text)) {
          const cleaned = stripRankLinks(acc)
          if (cleaned && cleaned !== acc) {
            acc = cleaned
            updateSession(sessionId, (s) => ({
              ...s,
              messages: s.messages.map((m) => (m.id === assistantId ? { ...m, text: cleaned } : m)),
            }))
          }
          void attachRankCard(sessionId, assistantId, text)
        }
      } catch (err) {
        // 流式失败：没吐字就用本地兜底，已经吐了字就保留现有内容
        if (!started) {
          appendMessage(sessionId, {
            id: assistantId,
            role: 'assistant',
            time: Date.now(),
            text: `${local}\n\n（这次连接中断了${err instanceof Error && err.name === 'TimeoutError' ? '，模型两分钟没吐字' : ''}，再问一次试试）`,
          })
        }
      } finally {
        finish()
      }
    })()
  }

  /**
   * 给一条回答挂上一分一档卡片：先取官方公告地址，再让后端把公告整理成本地 PDF。
   * 卡片先以「整理中」出现，取不到就显示取不到、并留官方公告入口，不影响文字回答。
   */
  function attachRankCard(sessionId: string, messageId: string, asked: string) {
    const yearHit = asked.match(/20\d{2}/)
    const year = yearHit ? Number(yearHit[0]) : undefined

    const patch = (rank: RankCard) =>
      updateSession(sessionId, (s) => ({
        ...s,
        messages: s.messages.map((m) => (m.id === messageId ? { ...m, rank } : m)),
      }))

    // 先放一个占位卡：一方面马上就显示「加载中」，另一方面旧对话补挂时不会因为
    // 请求失败而反复重试（有 rank 就算挂过了）。已经在的卡片保留标题等已知字段，别闪成空白
    const keep = sessions.find((s) => s.id === sessionId)?.messages.find((m) => m.id === messageId)?.rank
    const pending: RankCard = {
      province: keep?.province ?? place?.province ?? '四川省',
      year: keep?.year ?? year ?? null,
      title: keep?.title ?? '',
      authority: keep?.authority ?? null,
      published: keep?.published ?? null,
      noticeUrl: keep?.noticeUrl ?? null,
      sections: keep?.sections ?? [],
      pdfUrl: keep?.pdfUrl ?? null,
      note: null,
      pdfState: 'loading',
    }
    patch(pending)

    void (async () => {
      try {
        const found = await getScoreRank({
          province: place?.province,
          year,
          lat: place?.lat,
          lng: place?.lng,
        })
        if (!found.year) {
          patch({ ...pending, note: found.note ?? null, pdfState: 'missing' })
          return
        }

        const base: RankCard = {
          ...pending,
          province: found.province,
          year: found.year,
          title: found.title ?? '',
          authority: found.authority ?? null,
          published: found.published ?? null,
          noticeUrl: found.url ?? null,
          note: found.note ?? null,
        }
        patch(base)

        // 截图和 PDF 是一次请求一起给的：按类别分好的图给卡片铺，PDF 只留着导出
        const pdf = await getScoreRankPdf({ province: found.province, year: found.year })
        const sections = pdf.sections ?? []
        patch({
          ...base,
          sections,
          pdfUrl: pdf.url,
          note: pdf.note ?? base.note,
          pdfState: sections.length ? 'ready' : 'missing',
        })
      } catch {
        patch({ ...pending, note: '这次没取到官方分段表，刷新或再问一次试试。', pdfState: 'missing' })
      }
    })()
  }

  function handleNew() {
    const s = makeSession()
    scrollTopRef.current = true
    setSessions((prev) => [s, ...prev])
    setActiveId(s.id)
    setInput('')
    setThinking(false)
    setSidebarOpen(false)
    if (authed) void saveHistorySession(s).catch(() => undefined)
  }

  function askDelete(id: string) {
    const target = sessions.find((s) => s.id === id)
    setPendingDelete({ id, title: target?.title || '这条对话' })
  }

  function confirmDelete() {
    if (!pendingDelete) return
    const { id } = pendingDelete
    const remain = sessions.filter((s) => s.id !== id)
    if (remain.length) {
      setSessions(remain)
      if (id === activeId) setActiveId(remain[0].id)
    } else {
      const fresh = makeSession()
      setSessions([fresh])
      setActiveId(fresh.id)
      void saveHistorySession(fresh).catch(() => undefined)
    }
    // 库里同步删掉，换设备登录也不会再看到
    void deleteHistorySession(id).catch(() => undefined)
    setPendingDelete(null)
    flash('已删除该对话')
  }

  function exitAccount() {
    void logout()
    clearSession()
    purgeLegacyKeys()
    setSessions([])
    setActiveId('')
    setSettingsReady(false)
    setSettings((prev) => ({ ...defaultSettings, theme: prev.theme }))
    setThinking(false)
    setSettingsOpen(false)
    setAuthed(false)
    setAuthUser(null)
    setLocalAuthUser(null)
    setAuthNotice('')
  }

  function deleteAccount() {
    // 注销：账号名下的对话与设置一起删掉
    for (const s of sessions) void deleteHistorySession(s.id).catch(() => undefined)
    void deleteSettings()
    void logout()
    clearSession()
    purgeLegacyKeys()
    setSessions([])
    setActiveId('')
    setSettingsReady(false)
    setSettings((prev) => ({ ...defaultSettings, theme: prev.theme }))
    setThinking(false)
    setSettingsOpen(false)
    setAuthed(false)
    setAuthUser(null)
    setLocalAuthUser(null)
    setAuthNotice('账号已注销，云端与本机资料已全部删除')
  }

  function handleFormSubmit(messageId: string, form: ScoreForm) {
    if (!active) return
    const sessionId = active.id
    const submitted: ScoreForm = { ...form, submittedAt: Date.now() }

    updateSession(sessionId, (s) => ({
      ...s,
      title: `${shortName(form.province)}${form.major ? ` · ${form.major}` : ''} 院校分析`,
      // 提交内容由卡片本身承载，不再重复插一条用户气泡；重填提交时旧结果同时清掉，只留最新一份
      messages: s.messages
        .map((m) => (m.id === messageId ? { ...m, form: submitted } : m))
        .filter((m) => !m.analysis),
    }))

    setThinking(true)
    // 提表和发消息一样要立刻“正在…”气泡，不然这 1 秒像卡死
    setThinkingKind('form')
    setAwaiting(true)
    if (timerRef.current) window.clearTimeout(timerRef.current)
    timerRef.current = window.setTimeout(() => {
      void (async () => {
        // 后端返回的就是库里全量院校（含平均分/计划/排名判断），失败时绝不拿本地演示数据顶替，
        // 否则会冒出一张「5 所院校、0 个专业行」的假卡，看起来像数据丢了
        let analysis: Analysis | undefined
        let failed = false
        if (apiEnabled && submitted.province) {
          analysis = await postAnalysis(submitted).catch(() => {
            failed = true
            return undefined
          })
        } else {
          analysis = analyzeForm(submitted)
        }

        setThinking(false)
        setAwaiting(false)
        if (failed || !analysis) {
          setSessions((prev) =>
            prev.map((s) =>
              s.id === sessionId
                ? {
                    ...s,
                    updatedAt: Date.now(),
                    messages: [
                      ...s.messages,
                      {
                        id: uid('m'),
                        role: 'assistant',
                        time: Date.now(),
                        text: '分析服务这次没算完（模型超时），分数不用重填，点卡片上的「重新填写」再提交一次就行。',
                      },
                    ],
                  }
                : s,
            ),
          )
          return
        }
        setSessions((prev) =>
          prev.map((s) =>
            s.id === sessionId
              ? {
                  ...s,
                  updatedAt: Date.now(),
                  messages: [
                    ...s.messages,
                    {
                      id: uid('m'),
                      role: 'assistant',
                      time: Date.now(),
                      text: `按 ${shortName(submitted.province)} 科目折算，下面是库里真实录取分的院校梯队。`,
                      analysis,
                    },
                  ],
                }
              : s,
          ),
        )
        if (settingsRef.current.notifySound) chime()
      })()
    }, apiEnabled ? 120 : 1100)
  }

  /** 第一句话发出去后，用后端总结的短语替换默认标题；失败就保持原样 */
  function nameSession(session: Session, text: string) {
    if (session.title !== DEFAULT_TITLE) return
    if (titledRef.current.has(session.id)) return
    titledRef.current.add(session.id)
    if (!apiEnabled) return
    void suggestTitle(text, place?.province).then((title) => {
      if (!title) return
      updateSession(session.id, (s) => (s.title === DEFAULT_TITLE ? { ...s, title } : s))
    })
  }

  function send(text: string) {
    const value = text.trim()
    if (!value || !active || thinking) return
    appendMessage(active.id, { id: uid('m'), role: 'user', time: Date.now(), text: value })
    setInput('')
    nameSession(active, value)
    reply(active.id, value)
  }

  function toggleSidebar() {
    const isMobile = window.matchMedia('(max-width: 960px)').matches
    if (isMobile) {
      setSidebarOpen((v) => !v)
      return
    }
    setSettings((prev) => ({ ...prev, sidebarCollapsed: !prev.sidebarCollapsed }))
  }

  if (booting) {
    return (
      <div className="boot">
        <div className="boot__logo">
          <img src="/icon-192.png" alt="" />
        </div>
        <p>正在恢复登录状态…</p>
      </div>
    )
  }

  if (!authed) {
    return (
      <LoginPage
        notice={authNotice}
        onLogin={(user) => {
          setAuthUser(user)
          setLocalAuthUser(user)
          setAuthNotice('')
          setAuthed(true)
        }}
      />
    )
  }

  if (!historyReady) {
    return (
      <div className="boot">
        <div className="boot__logo">
          <img src="/icon-192.png" alt="" />
        </div>
        <p>正在读取你的对话…</p>
      </div>
    )
  }

  return (    <div
      className={`app ${sidebarOpen ? 'sidebar-open' : ''} ${
        settings.sidebarCollapsed ? 'is-collapsed' : ''
      }`}
    >
      <Sidebar
        sessions={sessions}
        activeId={active?.id ?? ''}
        collapsed={settings.sidebarCollapsed}
        onSelect={(id) => {
          setActiveId(id)
          setSidebarOpen(false)
        }}
        onNew={handleNew}
        onDelete={askDelete}
        onOpenSettings={() => setSettingsOpen(true)}
        onToggleCollapse={toggleSidebar}
      />

      <div className="sidebar-backdrop" onClick={() => setSidebarOpen(false)} />

      <main className="chat">
        <header className="topbar">
          <button
            type="button"
            className="icon-btn topbar__menu"
            onClick={() => setSidebarOpen((v) => !v)}
            aria-label="打开对话列表"
            title="对话列表"
          >
            <IconPanel size={18} />
          </button>
          <h1 className="topbar__name">{active?.title ?? DEFAULT_TITLE}</h1>
          {place && (place.city || place.province) ? (
            <span className="topbar__place" title={place.city ? '当前定位' : '未授权定位，按默认报考省份'}>
              <IconPin size={12} />
              {place.city || place.province}
            </span>
          ) : null}
        </header>

        <div className="messages" ref={scrollRef}>
          <div className="messages__inner">
            {active?.messages.map((m) => (
              <MessageItem
                key={m.id}
                message={m}
                onFormSubmit={handleFormSubmit}
                userAvatar={settings.avatar}
                userName={settings.profileName}
                defaultProvince={place?.province}
              />
            ))}

            {thinking && awaiting && (
              <div className="msg msg--assistant">
                <div className="avatar">
                  <img src="/icon-192.png" alt="" />
                </div>
                <div className="msg__body">
                  <div className="bubble bubble--typing">
                    <span />
                    <span />
                    <span />
                    <em>
                      <IconSpark size={13} />{' '}
                      {thinkingKind === 'form'
                        ? '正在按院校线比对你的分数'
                        : waited >= 6
                          ? '正在查库或核对官方信息'
                          : '正在整理'}
                      {waited >= 3 ? ` · 已等 ${waited}s` : ''}
                    </em>
                  </div>
                </div>
              </div>
            )}
          </div>
        </div>

        <Composer
          value={input}
          disabled={thinking}
          ctrlEnter={settings.sendWithCtrlEnter}
          onChange={setInput}
          onSend={() => send(input)}
          onQuickSend={send}
        />
      </main>

      <SettingsDialog
        open={settingsOpen}
        settings={settings}
        account={authUser?.username}
        email={authUser?.email ?? null}
        onClose={() => setSettingsOpen(false)}
        onChange={(patch) => {
          setSettings((prev) => ({ ...prev, ...patch }))
          // 资料改动同时镜像回当前用户，侧栏和消息头像立刻跟着变
          if (patch.profileName !== undefined || patch.avatar !== undefined) {
            setLocalAuthUser((prev) =>
              prev
                ? {
                    ...prev,
                    displayName: patch.profileName ?? prev.displayName,
                    avatar: patch.avatar ?? prev.avatar,
                  }
                : prev,
            )
          }
        }}
        onEmailChanged={(mail) => setLocalAuthUser((prev) => (prev ? { ...prev, email: mail } : prev))}
        onExitAccount={exitAccount}
        onDeleteAccount={deleteAccount}
      />

      <ConfirmDialog
        open={!!pendingDelete}
        title={`删除「${pendingDelete?.title ?? ''}」？`}
        description="这条对话的消息、填写过的分数和分析结果都会一起删掉，删除后无法恢复。"
        confirmText="删除"
        onCancel={() => setPendingDelete(null)}
        onConfirm={confirmDelete}
      />

      {toast && <div className="toast">{toast}</div>}
    </div>
  )
}
