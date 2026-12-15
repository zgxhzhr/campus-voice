import { HttpResponse, delay, http as mswHttp } from 'msw'
import type { Emotion, FeedbackImage, FeedbackStatus } from '@/api/types'
import { ADMIN_CREDENTIALS, DRAFTS, TAG_SEED, feedbackStore, replyStore } from './seed'

/** 模拟后端契约：HTTP 状态码与 body.code 一致 */
function ok<T>(data: T) {
  return HttpResponse.json({ code: 0, message: 'ok', data, timestamp: Date.now() })
}

function bizFail(code: number, message: string) {
  return HttpResponse.json({ code, message, data: null, timestamp: Date.now() }, { status: code })
}

function authorized(request: Request, realm: 'student' | 'admin'): boolean {
  const auth = request.headers.get('Authorization') || ''
  return auth.startsWith(`Bearer ${realm}-`)
}

function find(id: string | readonly string[] | undefined) {
  return feedbackStore.find((f) => String(f.id) === String(id))
}

function tokens(realm: 'student' | 'admin') {
  return {
    token: `${realm}-${Date.now()}`,
    refreshToken: `${realm}-refresh-${Date.now()}`,
    type: realm.toUpperCase(),
  }
}

const ALLOWED_TRANSITIONS: Record<FeedbackStatus, FeedbackStatus[]> = {
  PENDING: ['HANDLING', 'REJECTED'],
  HANDLING: ['REPLIED', 'PENDING'],
  REPLIED: ['CLOSED', 'HANDLING'],
  CLOSED: ['PENDING'],
  REJECTED: ['PENDING'],
  MERGED: [],
}

export const handlers = [
  // ---------- 公共接口 ----------
  mswHttp.get('/api/v1/tags', async () => {
    await delay(150)
    return ok(TAG_SEED)
  }),

  // ---------- 学生端认证 ----------
  mswHttp.post('/api/v1/student/auth/send-code', async ({ request }) => {
    await delay(400)
    const body = (await request.json()) as { email?: string }
    if (!body.email || !/^\S+@\S+\.\S+$/.test(body.email)) return bizFail(400, '邮箱格式不正确')
    return ok({ sent: true, cooldownSeconds: 60, devCode: '123456' })
  }),

  mswHttp.post('/api/v1/student/auth/verify-code', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { email?: string; code?: string }
    if (body.code !== '123456') return bizFail(401, '验证码不正确，开发环境请填 123456')
    return ok(tokens('student'))
  }),

  mswHttp.post('/api/v1/student/auth/refresh-token', async ({ request }) => {
    await delay(200)
    const body = (await request.json()) as { refreshToken?: string }
    if (!body.refreshToken?.startsWith('student-')) return bizFail(401, 'refreshToken 无效')
    return ok(tokens('student'))
  }),

  // ---------- 学生端意见 ----------
  mswHttp.post('/api/v1/student/feedback', async ({ request }) => {
    await delay(600)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const body = (await request.json()) as { title: string; content: string; tagId?: number }
    const id = Math.max(...feedbackStore.map((f) => f.id)) + 1
    const now = new Date().toISOString()
    const item = {
      id,
      studentId: 1,
      title: body.title,
      content: body.content,
      tagId: body.tagId ?? null,
      emotion: 'NEUTRAL' as const,
      emotionScore: 0.5,
      status: 'PENDING' as const,
      aiConfidence: 0.71,
      createdAt: now,
      updatedAt: now,
      images: [],
    }
    feedbackStore.unshift(item)
    return ok(item)
  }),

  mswHttp.get('/api/v1/student/feedback/mine', async ({ request }) => {
    await delay(350)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const url = new URL(request.url)
    const page = Number(url.searchParams.get('page') || 1)
    const size = Number(url.searchParams.get('size') || 10)
    const start = (page - 1) * size
    return ok({
      records: feedbackStore.slice(start, start + size),
      total: feedbackStore.length,
      page,
      size,
      pages: Math.ceil(feedbackStore.length / size),
    })
  }),

  mswHttp.get('/api/v1/student/feedback/:id', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    return item ? ok(item) : bizFail(404, '意见不存在')
  }),

  mswHttp.get('/api/v1/student/feedback/:id/replies', async ({ request, params }) => {
    await delay(250)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    return ok(replyStore.filter((r) => String(r.feedbackId) === String(params.id)))
  }),

  mswHttp.post('/api/v1/student/feedback/:id/reply', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.status !== 'REPLIED') return bizFail(400, '仅已回复的意见可补充信息')
    const body = (await request.json()) as { content: string }
    replyStore.push({
      id: Date.now(),
      feedbackId: item.id,
      senderRole: 'STUDENT',
      replyContent: body.content,
      replyType: 'SUPPLEMENT',
      createdAt: new Date().toISOString(),
    })
    item.status = 'HANDLING'
    return ok(null)
  }),

  mswHttp.post('/api/v1/student/feedback/:id/upload', async ({ request, params }) => {
    await delay(500)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const image: FeedbackImage = {
      id: Date.now(),
      fileName: 'screenshot.png',
      fileSize: 1024,
      mimeType: 'image/png',
      url: 'data:image/svg+xml;utf8,<svg xmlns="http://www.w3.org/2000/svg" width="320" height="240"><rect width="320" height="240" fill="%23e8e4da"/><text x="160" y="128" text-anchor="middle" fill="%23555" font-size="16">mock image</text></svg>',
      createdAt: new Date().toISOString(),
    }
    item.images = [...(item.images ?? []), image]
    return ok(image)
  }),

  mswHttp.get('/api/v1/student/tags/suggest', async ({ request }) => {
    await delay(200)
    const url = new URL(request.url)
    const prefix = url.searchParams.get('prefix') || ''
    const names = TAG_SEED.map((t) => t.name)
    return ok(prefix ? names.filter((n) => n.includes(prefix)) : names)
  }),

  // ---------- 管理端认证 ----------
  mswHttp.post('/api/v1/admin/auth/login', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { username: string; password: string }
    if (
      body.username !== ADMIN_CREDENTIALS.username ||
      body.password !== ADMIN_CREDENTIALS.password
    ) {
      return bizFail(401, '账号或密码不正确')
    }
    return ok(tokens('admin'))
  }),

  mswHttp.post('/api/v1/admin/auth/refresh-token', async ({ request }) => {
    await delay(200)
    const body = (await request.json()) as { refreshToken?: string }
    if (!body.refreshToken?.startsWith('admin-')) return bizFail(401, 'refreshToken 无效')
    return ok(tokens('admin'))
  }),

  // ---------- 管理端意见 ----------
  mswHttp.get('/api/v1/admin/feedback', async ({ request }) => {
    await delay(400)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const url = new URL(request.url)
    const page = Number(url.searchParams.get('page') || 1)
    const size = Number(url.searchParams.get('size') || 10)
    const tagId = url.searchParams.get('tagId') || ''
    const status = url.searchParams.get('status') || ''
    const emotion = url.searchParams.get('emotion') || ''

    let rows = [...feedbackStore]
    if (tagId) rows = rows.filter((f) => String(f.tagId) === tagId)
    if (status) rows = rows.filter((f) => f.status === status)
    if (emotion) rows = rows.filter((f) => f.emotion === emotion)
    rows.sort((a, b) => String(a.emotion).localeCompare(String(b.emotion)))

    const start = (page - 1) * size
    return ok({
      records: rows.slice(start, start + size),
      total: rows.length,
      page,
      size,
      pages: Math.ceil(rows.length / size),
    })
  }),

  mswHttp.get('/api/v1/admin/feedback/:id', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    return item ? ok(item) : bizFail(404, '意见不存在')
  }),

  mswHttp.get('/api/v1/admin/feedback/:id/replies', async ({ request, params }) => {
    await delay(250)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    return ok(replyStore.filter((r) => String(r.feedbackId) === String(params.id)))
  }),

  mswHttp.get('/api/v1/admin/feedback/:id/similar', async ({ request, params }) => {
    await delay(250)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const similar = feedbackStore
      .filter((f) => f.id !== item.id && f.tagId === item.tagId)
      .slice(0, 2)
      .map((f) => ({ feedbackId: f.id, title: f.title, similarity: 0.62 }))
    return ok(similar)
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/tag', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const body = (await request.json()) as { tagId: number }
    item.tagId = body.tagId
    return ok(null)
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/emotion', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const body = (await request.json()) as { emotion: Emotion }
    item.emotion = body.emotion
    return ok(null)
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/status', async ({ request, params }) => {
    await delay(350)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const body = (await request.json()) as { targetStatus: FeedbackStatus }
    if (!ALLOWED_TRANSITIONS[item.status]?.includes(body.targetStatus)) {
      return bizFail(400, `非法状态流转: ${item.status} -> ${body.targetStatus}`)
    }
    item.status = body.targetStatus
    item.updatedAt = new Date().toISOString()
    return ok(null)
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/ai-draft', async ({ request, params }) => {
    await delay(900)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    return ok({ draft: DRAFTS[item.id % DRAFTS.length] })
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/reply', async ({ request, params }) => {
    await delay(500)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.status !== 'HANDLING') return bizFail(400, `非法状态流转: ${item.status} -> REPLIED`)
    const body = (await request.json()) as { content: string }
    replyStore.push({
      id: Date.now(),
      feedbackId: item.id,
      senderRole: 'ADMIN',
      replyContent: body.content,
      replyType: 'MANUAL',
      createdAt: new Date().toISOString(),
    })
    item.status = 'REPLIED'
    item.updatedAt = new Date().toISOString()
    return ok(null)
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/merge', async ({ request, params }) => {
    await delay(500)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (!['PENDING', 'HANDLING'].includes(item.status)) {
      return bizFail(400, '仅待处理或处理中的意见可以合并')
    }
    const body = (await request.json()) as { sourceIds: number[] }
    if (!Array.isArray(body.sourceIds) || body.sourceIds.length === 0) {
      return bizFail(400, '请选择要合并的意见')
    }
    for (const sid of body.sourceIds) {
      const other = find(String(sid))
      if (!other) return bizFail(404, `源意见不存在: ${sid}`)
      if (other.id === item.id) return bizFail(400, '不能将意见合并到自身')
      if (!['PENDING', 'HANDLING'].includes(other.status)) {
        return bizFail(400, `仅待处理或处理中的意见可以合并，当前状态: ${other.status}`)
      }
    }
    for (const sid of body.sourceIds) {
      const other = find(String(sid))
      if (other) {
        other.status = 'MERGED'
        other.mergedFromId = item.id
      }
    }
    return ok(null)
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/reject', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.status !== 'PENDING') return bizFail(400, `非法状态流转: ${item.status} -> REJECTED`)
    item.status = 'REJECTED'
    item.updatedAt = new Date().toISOString()
    return ok(null)
  }),

  mswHttp.get('/api/v1/admin/stats/overview', async ({ request }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const byTag = TAG_SEED.map((t) => ({
      tagId: t.id,
      count: feedbackStore.filter((f) => f.tagId === t.id).length,
    }))
    const byEmotion: Record<string, number> = { POSITIVE: 0, NEGATIVE: 0, NEUTRAL: 0, UNCERTAIN: 0 }
    const byStatus: Record<string, number> = {
      PENDING: 0,
      HANDLING: 0,
      REPLIED: 0,
      CLOSED: 0,
      REJECTED: 0,
      MERGED: 0,
    }
    const stats: Record<string, number> = { total: feedbackStore.length, avgProcessHours: 18.4 }
    for (const f of feedbackStore) {
      if (f.tagId != null) {
        const key = `tag_${f.tagId}`
        stats[key] = (stats[key] || 0) + 1
      }
      if (f.emotion) {
        byEmotion[f.emotion] = (byEmotion[f.emotion] || 0) + 1
        const key = `emotion_${f.emotion}`
        stats[key] = (stats[key] || 0) + 1
      }
      byStatus[f.status] = (byStatus[f.status] || 0) + 1
      const skey = `status_${f.status}`
      stats[skey] = (stats[skey] || 0) + 1
    }
    return ok({ ...stats, byTag, byEmotion, byStatus })
  }),
]
