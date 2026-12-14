/** 与后端 08_前后端接口对接契约 一致 */

export type FeedbackStatus =
  | 'PENDING'
  | 'HANDLING'
  | 'REPLIED'
  | 'CLOSED'
  | 'REJECTED'
  | 'MERGED'

export type Emotion = 'POSITIVE' | 'NEGATIVE' | 'NEUTRAL' | 'UNCERTAIN'

/** 分类：后端用数字 ID，1 教学 / 2 后勤 / 3 设施 / 4 安全 / 5 其他 */
export type TagId = 1 | 2 | 3 | 4 | 5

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
  feedbackId: number
  minioPath: string
  fileName: string
  mimeType: string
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

/**
 * 统计：后端返回扁平 Map —— total、avgProcessHours，以及
 * tag_1..tag_5、emotion_NEGATIVE、status_PENDING 等计数键。
 */
export interface StatsOverview {
  total: number
  avgProcessHours: number
  [key: string]: number
}
