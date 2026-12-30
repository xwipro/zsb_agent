export type Role = 'user' | 'assistant'

export interface SubjectScore {
  id: string
  name: string
  score: string
  full: string
}

/** 考生类型：普通考生 / 退役大学生士兵 / 建档立卡专项 */
export type CandidateType = '普通' | '退役士兵' | '建档立卡'

export interface ScoreForm {
  province: string
  major: string
  candidateType: CandidateType
  subjects: SubjectScore[]
  submittedAt?: number
}

export type SchoolType = '公办' | '民办'

/** 一个专业某一年的计划与分数（现在只有 2026 / 2025 两年） */
export interface SchoolMajorStat {
  year: number
  /** 招生计划数，没公布就是 null */
  plan?: number | null
  minScore?: number | null
  /** 平均录取分，没公布就是 null（卡片显示 -） */
  avgScore?: number | null
  /** 最高录取分，没公布就是 null（卡片显示 -） */
  maxScore?: number | null
  /** 学费，元/年 */
  tuition?: number | null
  /** 就读校区 */
  campus?: string | null
  /** 老会话里存过推算分；现在不再推算，遇到 true 一律按未公布显示 - */
  estimated?: boolean
}

export interface SchoolMajor {
  name: string
  category?: string
  /** 最近两年，按年份倒序：stats[0] 是最新年 */
  stats?: SchoolMajorStat[]
  /** 旧会话里存的老结构，只为兼容历史消息 */
  batch?: string
  year?: number
  minScore?: number | null
  plan?: number | null
}

export interface SchoolRef {
  name: string
  /** 该校对口专业里的最低录取分，分档和展示都用它 */
  line?: number | null
  type: SchoolType
  /** 模型给出的分档理由（一句话） */
  reason?: string
  /** 与你专科专业对口、该校有录取分数据的本科专业 */
  majors?: SchoolMajor[]
  /** 对口专业都在同一个校区时才给，前端显示成「校名（校区）」 */
  campus?: string | null
  /** 学校官网首页，前端在办学性质后面给一个「官网」小链接 */
  website?: string | null
}

export interface BachelorOption {
  code?: string
  name: string
}

export interface BachelorGroup {
  cutCategory: string
  examSubjects?: string
  bachelor: BachelorOption[]
}

export interface AnalysisTier {
  level: TierLevel
  schools: SchoolRef[]
}

export type TierLevel = '冲刺' | '稳妥' | '保底'

export interface Analysis {
  province: string
  major: string
  candidateType: CandidateType
  total: number
  full: number
  rate: number
  scaled: number
  tiers: AnalysisTier[]
  /** 各档院校总数（tiers 里每档只展示前几所） */
  counts: Record<TierLevel, number>
  advice: string[]
  /** 本专科对照目录里该专科专业可报考的本科专业，按划线类别分组 */
  bachelorMajors?: BachelorGroup[]
  bachelorTotal?: number
}

/** 公告正文里的一张分段表截图（同源地址 + 原始宽高，用来先占位置） */
export interface ScoreRankImage {
  url: string
  w: number
  h: number
}

/**
 * 一个类别段落。考试院的分段表是按类别分开贴的，图片本身不带类别字样，
 * 类别来自公告里的小标题，后端解析好一起给过来。
 */
export interface ScoreRankSection {
  /** 切换用的短标签：理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵 */
  label: string
  /** 公告原话（阅读器里当小标题） */
  title: string
  /** 这一段适用的招生类型：普通 / 建档立卡、退役大学生士兵 */
  batch: string
  images: ScoreRankImage[]
}

/** 聊天里那张一分一档卡片：标题 + 官方公告 + 按类别分好的公告截图 */
export interface RankCard {
  province: string
  year: number | null
  title: string
  authority?: string | null
  published?: string | null
  noticeUrl?: string | null
  /** 按公告类别分好的段，前端按段切换、按段展示 */
  sections?: ScoreRankSection[]
  /** 同一批图拼成的 PDF（/upload/...，带类别页），只给「导出 PDF」用；没取到为 null */
  pdfUrl?: string | null
  note?: string | null
  /** loading = 还在从官方公告取图；idle = 存进库时把 loading 落成了 idle（刷新后会自动重取）；missing = 这次没取到 */
  pdfState: 'loading' | 'idle' | 'ready' | 'missing'
}

export interface ChatMessage {
  id: string
  role: Role
  time: number
  text?: string
  form?: ScoreForm
  analysis?: Analysis
  /** 问到一分一档时挂在回答下面的 PDF 卡片 */
  rank?: RankCard
}

export interface Session {
  id: string
  title: string
  createdAt: number
  updatedAt: number
  messages: ChatMessage[]
}

/** 一分一档查询结果；只留前端真正要用的字段，其余后端字段不再声明 */
export interface ScoreRank {
  province: string
  authority?: string | null
  year?: number | null
  title?: string | null
  /** 公告页地址（卡片上的「官方公告」入口） */
  url?: string | null
  published?: string | null
  note?: string | null
}

/** 从官方公告整理出来的内容；sections 是展示用的截图（按类别分段），url 是导出用的 PDF */
export interface ScoreRankPdf {
  province: string
  year?: number | null
  title?: string | null
  noticeUrl?: string | null
  url: string | null
  sections?: ScoreRankSection[]
  note?: string | null
}

export interface Settings {
  /** 界面主题：浅色 / 深色 */
  theme: 'light' | 'dark'
  sendWithCtrlEnter: boolean
  notifySound: boolean
  sidebarCollapsed: boolean
  /** 以下是账号资料（app_user）的镜像，只拿来渲染，不写进设置表 */
  profileName: string
  avatar: string
}
