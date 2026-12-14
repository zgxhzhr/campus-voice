/**
 * 所有接口路径的唯一来源。
 * 后端口径变更时只改这里（见 docs/02_接口契约.md §二 冲突项）。
 */
export const EP = {
  student: {
    sendCode: '/api/v1/student/auth/send-code',
    verifyCode: '/api/v1/student/auth/verify-code',
    refreshToken: '/api/v1/student/auth/refresh-token',
    submit: '/api/v1/student/feedback',
    mine: '/api/v1/student/feedback/mine',
    detail: (id: number | string) => `/api/v1/student/feedback/${id}`,
    reply: (id: number | string) => `/api/v1/student/feedback/${id}/reply`,
    upload: '/api/v1/student/upload',
  },
  admin: {
    login: '/api/v1/admin/auth/login',
    refreshToken: '/api/v1/admin/auth/refresh-token',
    list: '/api/v1/admin/feedback',
    detail: (id: number | string) => `/api/v1/admin/feedback/${id}`,
    tag: (id: number | string) => `/api/v1/admin/feedback/${id}/tag`,
    emotion: (id: number | string) => `/api/v1/admin/feedback/${id}/emotion`,
    status: (id: number | string) => `/api/v1/admin/feedback/${id}/status`,
    aiDraft: (id: number | string) => `/api/v1/admin/feedback/${id}/ai-draft`,
    reply: (id: number | string) => `/api/v1/admin/feedback/${id}/reply`,
    merge: (id: number | string) => `/api/v1/admin/feedback/${id}/merge`,
    reject: (id: number | string) => `/api/v1/admin/feedback/${id}/reject`,
    stats: '/api/v1/admin/stats/overview',
  },
} as const
