import { adminHttp, studentHttp } from './client'
import { EP } from './endpoints'
import type {
  AdminFeedbackQuery,
  BindIdentityPayload,
  CreateFeedbackPayload,
  Emotion,
  Feedback,
  FeedbackComment,
  FeedbackImage,
  FeedbackReply,
  FeedbackSquareItem,
  FeedbackStatus,
  IdentityBinding,
  LoginCodeSendResult,
  PageResult,
  SendCodeResult,
  SimilarItem,
  SmsSendResult,
  SquareQuery,
  StatsOverview,
  StudentAccount,
  TokenResult,
  UrgeResult,
} from './types'

export type { PageResult, StatsOverview }

export const studentApi = {
  sendCode: (email: string) =>
    studentHttp.post<SendCodeResult>(EP.student.sendCode, { email }),

  verifyCode: (email: string, code: string) =>
    studentHttp.post<TokenResult>(EP.student.verifyCode, { email, code }),

  /** v1.3 登录：identifier 可为手机号或邮箱 */
  sendLoginCode: (identifier: string) =>
    studentHttp.post<LoginCodeSendResult>(EP.student.loginCodeSend, { identifier }),

  loginByCode: (identifier: string, code: string) =>
    studentHttp.post<TokenResult>(EP.student.loginCode, { identifier, code }),

  loginByPassword: (identifier: string, password: string) =>
    studentHttp.post<TokenResult>(EP.student.loginPassword, { identifier, password }),

  /** 注册：手机号或邮箱 + 验证码 + 登录密码（验证码复用登录验证码接口） */
  register: (identifier: string, code: string, password: string) =>
    studentHttp.post<TokenResult>(EP.student.register, { identifier, code, password }),

  account: () => studentHttp.get<StudentAccount>(EP.student.account),

  setPassword: (newPassword: string, oldPassword?: string) =>
    studentHttp.post<StudentAccount>(EP.student.password, { oldPassword, newPassword }),

  sendChangeEmailCode: (email: string) =>
    studentHttp.post<SendCodeResult>(EP.student.emailSendCode, { email }),

  changeEmail: (email: string, code: string) =>
    studentHttp.post<StudentAccount>(EP.student.emailChange, { email, code }),

  logout: () => studentHttp.post<null>(EP.student.logout),

  identity: () => studentHttp.get<IdentityBinding>(EP.student.identity),

  sendSmsCode: (phone: string) =>
    studentHttp.post<SmsSendResult>(EP.student.smsSendCode, { phone }),

  bindIdentity: (payload: BindIdentityPayload) =>
    studentHttp.post<IdentityBinding>(EP.student.identityBind, payload),

  submit: (payload: CreateFeedbackPayload) =>
    studentHttp.post<Feedback>(EP.student.submit, payload),

  mine: (page = 1, size = 10) =>
    studentHttp.get<PageResult<Feedback>>(EP.student.mine, { page, size }),

  square: (query: SquareQuery) => {
    const params: Record<string, unknown> = {}
    if (query.page != null) params.page = query.page
    if (query.size != null) params.size = query.size
    if (query.tagId != null) params.tagId = query.tagId
    if (query.status) params.status = query.status
    if (query.sort) params.sort = query.sort
    return studentHttp.get<PageResult<FeedbackSquareItem>>(EP.student.square, params)
  },

  detail: (id: number | string) => studentHttp.get<Feedback>(EP.student.detail(id)),

  replies: (id: number | string) =>
    studentHttp.get<FeedbackReply[]>(EP.student.replies(id)),

  reply: (id: number | string, content: string) =>
    studentHttp.post<null>(EP.student.reply(id), { content }),

  upload: (id: number | string, file: File) => {
    const form = new FormData()
    form.append('file', file)
    return studentHttp.postForm<FeedbackImage>(EP.student.upload(id), form)
  },

  urge: (id: number | string) => studentHttp.post<UrgeResult>(EP.student.urge(id)),

  comments: (id: number | string, page = 1, size = 10) =>
    studentHttp.get<PageResult<FeedbackComment>>(EP.student.comments(id), { page, size }),

  addComment: (id: number | string, content: string) =>
    studentHttp.post<FeedbackComment>(EP.student.comments(id), { content }),

  deleteComment: (id: number | string, commentId: number | string) =>
    studentHttp.del<null>(EP.student.comment(id, commentId)),

  /** 后端实际返回分类名字符串数组，参数名是 prefix（08 契约未列，见问题清单 A3） */
  tagSuggest: (prefix?: string) =>
    studentHttp.get<string[]>(EP.student.tagSuggest, { prefix }),
}

export const adminApi = {
  login: (username: string, password: string) =>
    adminHttp.post<TokenResult>(EP.admin.login, { username, password }),

  logout: () => adminHttp.post<null>(EP.admin.logout),

  list: (query: AdminFeedbackQuery) =>
    adminHttp.get<PageResult<Feedback>>(EP.admin.list, { ...query }),

  detail: (id: number | string) => adminHttp.get<Feedback>(EP.admin.detail(id)),

  replies: (id: number | string) => adminHttp.get<FeedbackReply[]>(EP.admin.replies(id)),

  similar: (id: number | string) => adminHttp.get<SimilarItem[]>(EP.admin.similar(id)),

  updateTag: (id: number | string, tagId: number) =>
    adminHttp.put<null>(EP.admin.tag(id), { tagId }),

  updateEmotion: (id: number | string, emotion: Emotion) =>
    adminHttp.put<null>(EP.admin.emotion(id), { emotion }),

  updateStatus: (id: number | string, targetStatus: FeedbackStatus, reason?: string) =>
    adminHttp.put<null>(EP.admin.status(id), { targetStatus, reason }),

  aiDraft: (id: number | string) => adminHttp.post<{ draft: string }>(EP.admin.aiDraft(id), {}),

  reply: (id: number | string, content: string) =>
    adminHttp.post<null>(EP.admin.reply(id), { content }),

  merge: (id: number | string, sourceIds: number[]) =>
    adminHttp.post<null>(EP.admin.merge(id), { sourceIds }),

  revoke: (id: number | string, reason?: string) =>
    adminHttp.post<null>(EP.admin.revoke(id), { reason: reason?.trim() || undefined }),

  comments: (id: number | string, page = 1, size = 10) =>
    adminHttp.get<PageResult<FeedbackComment>>(EP.admin.comments(id), { page, size }),

  addComment: (id: number | string, content: string) =>
    adminHttp.post<FeedbackComment>(EP.admin.comments(id), { content }),

  deleteComment: (id: number | string, commentId: number | string) =>
    adminHttp.del<null>(EP.admin.comment(id, commentId)),

  unbanStudent: (studentId: number | string) =>
    adminHttp.put<null>(EP.admin.unbanStudent(studentId)),

  stats: () => adminHttp.get<StatsOverview>(EP.admin.stats),
}
