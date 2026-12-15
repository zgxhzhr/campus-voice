/** 与后端 08_前后端接口对接契约 一致 */

export type FeedbackStatus =
  | 'PENDING'
  | 'HANDLING'
  | 'REPLIED'
  | 'CLOSED'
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
