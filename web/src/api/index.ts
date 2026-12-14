import { adminHttp, http, studentHttp } from './client'
import { EP } from './endpoints'
import type {
  AdminFeedbackQuery,
  CreateFeedbackPayload,
  Feedback,
  FeedbackCategory,
  FeedbackDetail,
  Emotion,
  FeedbackStatus,
  PageResult,
  SendCodeResult,
  StatsOverview,
  TokenResult,
} from './types'

export type { PageResult, StatsOverview }

export const studentApi = {
  sendCode: (email: string) =>
    http.post<SendCodeResult>(studentHttp, EP.student.sendCode, { email }),

  verifyCode: (email: string, code: string) =>
    http.post<TokenResult>(studentHttp, EP.student.verifyCode, { email, code }),

  submit: (payload: CreateFeedbackPayload) =>
    http.post<{ id: number; code: string }>(studentHttp, EP.student.submit, payload),

  mine: (page = 1, size = 20) =>
    http.get<PageResult<Feedback>>(studentHttp, EP.student.mine, { page, size }),

  detail: (id: number | string) =>
    http.get<FeedbackDetail>(studentHttp, EP.student.detail(id)),

  reply: (id: number | string, content: string) =>
    http.post<{ id: number }>(studentHttp, EP.student.reply(id), { content }),
}

export const adminApi = {
  login: (username: string, password: string) =>
    http.post<TokenResult>(adminHttp, EP.admin.login, { username, password }),

  list: (query: AdminFeedbackQuery) =>
    http.get<PageResult<Feedback>>(adminHttp, EP.admin.list, { ...query }),

  detail: (id: number | string) =>
    http.get<FeedbackDetail>(adminHttp, EP.admin.detail(id)),

  updateTag: (id: number | string, category: FeedbackCategory) =>
    http.put<{ ok: boolean }>(adminHttp, EP.admin.tag(id), { category }),

  updateEmotion: (id: number | string, emotion: Emotion) =>
    http.put<{ ok: boolean }>(adminHttp, EP.admin.emotion(id), { emotion }),

  updateStatus: (id: number | string, targetStatus: FeedbackStatus, reason?: string) =>
    http.put<{ ok: boolean }>(adminHttp, EP.admin.status(id), { targetStatus, reason }),

  aiDraft: (id: number | string) =>
    http.post<{ draft: string }>(adminHttp, EP.admin.aiDraft(id), {}),

  reply: (id: number | string, content: string) =>
    http.post<{ id: number }>(adminHttp, EP.admin.reply(id), { content }),

  merge: (id: number | string, sourceIds: number[]) =>
    http.post<{ ok: boolean }>(adminHttp, EP.admin.merge(id), { sourceIds }),

  reject: (id: number | string, reason: string) =>
    http.post<{ ok: boolean }>(adminHttp, EP.admin.reject(id), { reason }),

  stats: () => http.get<StatsOverview>(adminHttp, EP.admin.stats),
}
