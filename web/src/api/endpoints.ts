/**
 * 接口路径唯一来源 —— 与后端 DDD §5 / 08_前后端接口对接契约 §六 一致。
 */
export const EP = {
  tags: '/api/v1/tags',
  student: {
    sendCode: '/api/v1/student/auth/send-code',
    verifyCode: '/api/v1/student/auth/verify-code',
    logout: '/api/v1/student/auth/logout',
    refreshToken: '/api/v1/student/auth/refresh-token',
    smsSendCode: '/api/v1/student/auth/sms/send-code',
    identity: '/api/v1/student/auth/identity',
    identityBind: '/api/v1/student/auth/identity/bind',
    submit: '/api/v1/student/feedback',
    mine: '/api/v1/student/feedback/mine',
    square: '/api/v1/student/feedback/square',
    detail: (id: number | string) => `/api/v1/student/feedback/${id}`,
    replies: (id: number | string) => `/api/v1/student/feedback/${id}/replies`,
    reply: (id: number | string) => `/api/v1/student/feedback/${id}/reply`,
    upload: (id: number | string) => `/api/v1/student/feedback/${id}/upload`,
    urge: (id: number | string) => `/api/v1/student/feedback/${id}/urge`,
    comments: (id: number | string) => `/api/v1/student/feedback/${id}/comments`,
    comment: (id: number | string, commentId: number | string) =>
      `/api/v1/student/feedback/${id}/comments/${commentId}`,
    tagSuggest: '/api/v1/student/tags/suggest',
  },
  admin: {
    login: '/api/v1/admin/auth/login',
    logout: '/api/v1/admin/auth/logout',
    refreshToken: '/api/v1/admin/auth/refresh-token',
    list: '/api/v1/admin/feedback',
    detail: (id: number | string) => `/api/v1/admin/feedback/${id}`,
    replies: (id: number | string) => `/api/v1/admin/feedback/${id}/replies`,
    similar: (id: number | string) => `/api/v1/admin/feedback/${id}/similar`,
    tag: (id: number | string) => `/api/v1/admin/feedback/${id}/tag`,
    emotion: (id: number | string) => `/api/v1/admin/feedback/${id}/emotion`,
    status: (id: number | string) => `/api/v1/admin/feedback/${id}/status`,
    aiDraft: (id: number | string) => `/api/v1/admin/feedback/${id}/ai-draft`,
    reply: (id: number | string) => `/api/v1/admin/feedback/${id}/reply`,
    merge: (id: number | string) => `/api/v1/admin/feedback/${id}/merge`,
    revoke: (id: number | string) => `/api/v1/admin/feedback/${id}/revoke`,
    comments: (id: number | string) => `/api/v1/admin/feedback/${id}/comments`,
    comment: (id: number | string, commentId: number | string) =>
      `/api/v1/admin/feedback/${id}/comments/${commentId}`,
    unbanStudent: (studentId: number | string) => `/api/v1/admin/students/${studentId}/unban`,
    stats: '/api/v1/admin/stats/overview',
  },
} as const
