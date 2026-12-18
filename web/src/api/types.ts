/** 与后端 08_前后端接口对接契约 一致 */

export type FeedbackStatus =
  | 'PENDING'
  | 'HANDLING'
  | 'REPLIED'
  | 'CLOSED'
  | 'PUBLICITY'
  | 'REJECTED'
  | 'MERGED'

export type Emotion = 'POSITIVE' | 'NEGATIVE' | 'NEUTRAL' | 'UNCERTAIN'

/** 分类 ID 由后端 /api/v1/tags 下发，前端不写死值域 */
export type TagId = number

/** GET /api/v1/tags */
export interface TagOption {
  id: number
  name: string
  color?: string | null
}

export interface ApiResult<T> {
  code: number
  message: string
  data: T
  timestamp?: number
}

export interface PageResult<T> {
  records: T[]
  total: number
  page: number
  size: number
  pages: number
}

/** 意见主表（后端 Feedback 实体） */
export interface Feedback {
  id: number
  studentId?: number
  title: string
  content: string
  tagId: number | null
  emotion: Emotion | null
  emotionScore: number | null
  status: FeedbackStatus
  aiConfidence: number | null
  mergedFromId?: number | null
  aiFlagged?: string | null
  createdAt: string
  updatedAt: string
  urgeCount?: number
  commentCount?: number
  publicityStartAt?: string | null
  publicityUntil?: string | null
  revokedAt?: string | null
  revokeReason?: string | null
  /** 仅详情接口返回（FeedbackDetailVO） */
  images?: FeedbackImage[]
}

/** 回复历史（后端 FeedbackReply 实体，字段名是 replyContent / senderRole） */
export interface FeedbackReply {
  id: number
  feedbackId: number
  senderRole: 'STUDENT' | 'ADMIN'
  replyContent: string
  replyType?: string
  createdAt: string
}

export interface SimilarItem {
  feedbackId: number
  title: string
  similarity: number
}

export interface FeedbackImage {
  id: number
  fileName: string | null
  fileSize: number | null
  mimeType: string | null
  url: string
  createdAt: string
}

/** 认证响应（后端 TokenResponse） */
export interface TokenResult {
  token: string
  refreshToken: string
  type: string
}

/** 发送验证码响应：dev 降级时回显 devCode */
export interface SendCodeResult {
  sent: boolean
  cooldownSeconds?: number
  devCode?: string
}

/** POST /student/auth/login/code/send：identifier 自动识别手机号/邮箱 */
export interface LoginCodeSendResult extends SendCodeResult {
  channel?: 'email' | 'sms'
}

/** 学生账号安全信息（脱敏） */
export interface StudentAccount {
  hasEmail: boolean
  emailMasked?: string | null
  hasPhone: boolean
  phoneMasked?: string | null
  hasPassword: boolean
}

/** POST /student/auth/sms/send-code */
export type SmsSendResult = SendCodeResult

/** GET /student/auth/identity、POST /student/auth/identity/bind */
export interface IdentityBinding {
  bound: boolean
  studentNoBound?: boolean
  nameBound?: boolean
  phoneBound?: boolean
  /** 脱敏展示码，形如 CV-AB12CD；不返回任何明文 PII */
  displayCode?: string | null
  boundAt?: string | null
}

export interface BindIdentityPayload {
  studentNo: string
  name: string
  phone: string
  code: string
}

/** GET /student/feedback/square */
export interface SquareQuery {
  page?: number
  size?: number
  tagId?: number | null
  status?: string
  sort?: 'hot' | 'latest'
}

/** 广场列表项：Feedback 全部字段 + 互动状态 */
export interface FeedbackSquareItem extends Feedback {
  /** 当前学生是否已代催过 */
  urgedByMe: boolean
  /** 是否为当前学生自己的意见（true 时禁用代催按钮） */
  mine: boolean
}

/** POST /student/feedback/{id}/urge */
export interface UrgeResult {
  feedbackId: number
  urgeCount: number
  urged: boolean
}

/** 评论（不暴露评论人 ID） */
export interface FeedbackComment {
  id: number
  feedbackId: number
  authorRole: 'STUDENT' | 'ADMIN'
  /** 展示名：'管理员' 或 '匿名同学#xxxx' */
  authorLabel: string
  content: string
  /** 当前登录人是否可删除该评论（学生仅本人评论为 true；管理员可删任意评论） */
  mine: boolean
  createdAt: string
}

export interface CreateFeedbackPayload {
  title: string
  content: string
  tagId: number | null
}

export interface AdminFeedbackQuery {
  page?: number
  size?: number
  tagId?: number | null
  status?: string
  emotion?: string
}

/** 统计：结构化字段为主，旧扁平键仅保留兼容 */
export interface StatsOverview {
  total: number
  avgProcessHours: number
  byTag?: { tagId: number; count: number }[]
  byEmotion?: Record<string, number>
  byStatus?: Record<string, number>
  emotion_NEGATIVE?: number
}
