export type FeedbackStatus = 'PENDING' | 'HANDLING' | 'REPLIED' | 'CLOSED' | 'REJECTED'
export type FeedbackCategory = 'TEACHING' | 'LOGISTICS' | 'FACILITY' | 'SAFETY' | 'OTHER'
export type Emotion = 'POSITIVE' | 'NEUTRAL' | 'NEGATIVE'

export interface ApiResult<T> {
  code: number
  message: string
  data: T
}

export interface PageResult<T> {
  records: T[]
  total: number
  page: number
  size: number
}

export interface Feedback {
  id: number
  code: string
  title: string
  content: string
  category: FeedbackCategory
  categoryConfidence?: number
  emotion?: Emotion
  emotionScore?: number
  status: FeedbackStatus
  images: string[]
  createdAt: string
  updatedAt: string
  aiSuggested: boolean
}

export interface Reply {
  id: number
  author: 'STUDENT' | 'ADMIN'
  content: string
  createdAt: string
}

export interface SimilarItem {
  id: number
  code: string
  title: string
  similarity: number
}

export interface FeedbackDetail extends Feedback {
  replies: Reply[]
  similar: SimilarItem[]
  rejectReason?: string
}

export interface StatsOverview {
  total: number
  byCategory: Partial<Record<FeedbackCategory, number>>
  byEmotion: Partial<Record<Emotion, number>>
  avgHandleHours: number
}

export interface SendCodeResult {
  cooldownSeconds: number
}

export interface TokenResult {
  token: string
  expiresAt: string
}

export interface CreateFeedbackPayload {
  title: string
  content: string
  category: FeedbackCategory
  images?: string[]
}

export interface AdminFeedbackQuery {
  page?: number
  size?: number
  category?: FeedbackCategory | ''
  status?: FeedbackStatus | ''
  emotion?: Emotion | ''
  keyword?: string
}
