import { HttpResponse, delay, http as mswHttp } from 'msw'
import type { Emotion, FeedbackCategory, FeedbackStatus } from '@/api/types'
import { ADMIN_CREDENTIALS, DRAFTS, feedbackStore } from './seed'

function ok<T>(data: T) {
  return HttpResponse.json({ code: 0, message: 'ok', data })
}

function fail(message: string, code = 400) {
  return HttpResponse.json({ code, message, data: null }, { status: 200 })
}

function authorized(request: Request, realm: 'student' | 'admin'): boolean {
  const auth = request.headers.get('Authorization') || ''
  return auth.startsWith(`Bearer ${realm}-`)
}

function find(id: string | readonly string[] | undefined) {
  return feedbackStore.find((f) => String(f.id) === String(id))
}

export const handlers = [
  // ---------- 学生端 ----------
  mswHttp.post('/api/v1/student/auth/send-code', async ({ request }) => {
    await delay(400)
    const body = (await request.json()) as { email?: string }
    if (!body.email || !/^\S+@\S+\.\S+$/.test(body.email)) return fail('邮箱格式不正确')
    return ok({ cooldownSeconds: 60 })
  }),

  mswHttp.post('/api/v1/student/auth/verify-code', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { email?: string; code?: string }
    if (body.code !== '123456') return fail('验证码不正确，开发环境请填 123456')
    return ok({
      token: `student-${Date.now()}`,
      expiresAt: new Date(Date.now() + 30 * 86400_000).toISOString(),
    })
  }),

  mswHttp.post('/api/v1/student/auth/refresh-token', async ({ request }) => {
    await delay(200)
    if (!authorized(request, 'student')) return fail('登录已过期', 401)
    return ok({
      token: `student-${Date.now()}`,
      expiresAt: new Date(Date.now() + 30 * 86400_000).toISOString(),
    })
  }),

  mswHttp.post('/api/v1/student/feedback', async ({ request }) => {
    await delay(600)
    if (!authorized(request, 'student')) return fail('请先验证邮箱', 401)
    const body = (await request.json()) as {
      title: string
      content: string
      category: FeedbackCategory
    }
    const id = Math.max(...feedbackStore.map((f) => f.id)) + 1
    const now = new Date().toISOString()
    feedbackStore.unshift({
      id,
      code: `2026-${String(400 + id).padStart(4, '0')}`,
      title: body.title,
      content: body.content,
      category: body.category,
      categoryConfidence: 0.71,
      emotion: 'NEUTRAL',
      emotionScore: 0.5,
      status: 'PENDING',
      images: [],
      createdAt: now,
      updatedAt: now,
      aiSuggested: true,
      replies: [],
      similar: [],
    })
    return ok({ id, code: `2026-${String(400 + id).padStart(4, '0')}` })
  }),

  mswHttp.get('/api/v1/student/feedback/mine', async ({ request }) => {
    await delay(350)
    if (!authorized(request, 'student')) return fail('请先验证邮箱', 401)
    const url = new URL(request.url)
    const page = Number(url.searchParams.get('page') || 1)
    const size = Number(url.searchParams.get('size') || 20)
    const start = (page - 1) * size
    return ok({
      records: feedbackStore.slice(start, start + size),
      total: feedbackStore.length,
      page,
      size,
    })
  }),

  mswHttp.get('/api/v1/student/feedback/:id', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'student')) return fail('请先验证邮箱', 401)
    const item = find(params.id)
    return item ? ok(item) : fail('意见不存在', 404)
  }),

  mswHttp.post('/api/v1/student/feedback/:id/reply', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'student')) return fail('请先验证邮箱', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { content: string }
    item.replies.push({
      id: Date.now(),
      author: 'STUDENT',
      content: body.content,
      createdAt: new Date().toISOString(),
    })
    item.status = 'HANDLING'
    return ok({ id: Date.now() })
  }),

  // ---------- 管理端 ----------
  mswHttp.post('/api/v1/admin/auth/login', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { username: string; password: string }
    if (
      body.username !== ADMIN_CREDENTIALS.username ||
      body.password !== ADMIN_CREDENTIALS.password
    ) {
      return fail('账号或密码不正确')
    }
    return ok({
      token: `admin-${Date.now()}`,
      expiresAt: new Date(Date.now() + 8 * 3600_000).toISOString(),
    })
  }),

  mswHttp.post('/api/v1/admin/auth/refresh-token', async ({ request }) => {
    await delay(200)
    if (!authorized(request, 'admin')) return fail('登录已过期', 401)
    return ok({
      token: `admin-${Date.now()}`,
      expiresAt: new Date(Date.now() + 8 * 3600_000).toISOString(),
    })
  }),

  mswHttp.get('/api/v1/admin/feedback', async ({ request }) => {
    await delay(400)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const url = new URL(request.url)
    const page = Number(url.searchParams.get('page') || 1)
    const size = Number(url.searchParams.get('size') || 20)
    const category = url.searchParams.get('category') || ''
    const status = url.searchParams.get('status') || ''
    const emotion = url.searchParams.get('emotion') || ''
    const keyword = (url.searchParams.get('keyword') || '').trim()

    let rows = [...feedbackStore]
    if (category) rows = rows.filter((f) => f.category === category)
    if (status) rows = rows.filter((f) => f.status === status)
    if (emotion) rows = rows.filter((f) => f.emotion === emotion)
    if (keyword) {
      rows = rows.filter(
        (f) => f.title.includes(keyword) || f.content.includes(keyword) || f.code.includes(keyword),
      )
    }
    const start = (page - 1) * size
    return ok({ records: rows.slice(start, start + size), total: rows.length, page, size })
  }),

  mswHttp.get('/api/v1/admin/feedback/:id', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    return item ? ok(item) : fail('意见不存在', 404)
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/tag', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { category: FeedbackCategory }
    item.category = body.category
    item.aiSuggested = false
    return ok({ ok: true })
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/emotion', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { emotion: Emotion }
    item.emotion = body.emotion
    item.aiSuggested = false
    return ok({ ok: true })
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/status', async ({ request, params }) => {
    await delay(350)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { targetStatus: FeedbackStatus }
    item.status = body.targetStatus
    item.updatedAt = new Date().toISOString()
    return ok({ ok: true })
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/ai-draft', async ({ request, params }) => {
    await delay(900)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const draft = DRAFTS[item.id % DRAFTS.length]
    return ok({ draft })
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/reply', async ({ request, params }) => {
    await delay(500)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { content: string }
    item.replies.push({
      id: Date.now(),
      author: 'ADMIN',
      content: body.content,
      createdAt: new Date().toISOString(),
    })
    item.status = 'REPLIED'
    item.updatedAt = new Date().toISOString()
    return ok({ id: Date.now() })
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/merge', async ({ request, params }) => {
    await delay(500)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { sourceIds: number[] }
    for (const sid of body.sourceIds) {
      const other = find(String(sid))
      if (other) other.status = 'CLOSED'
    }
    item.similar = []
    return ok({ ok: true })
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/reject', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const item = find(params.id)
    if (!item) return fail('意见不存在', 404)
    const body = (await request.json()) as { reason: string }
    item.status = 'REJECTED'
    item.rejectReason = body.reason
    item.updatedAt = new Date().toISOString()
    return ok({ ok: true })
  }),

  mswHttp.get('/api/v1/admin/stats/overview', async ({ request }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return fail('未登录', 401)
    const byCategory: Record<string, number> = {}
    const byEmotion: Record<string, number> = {}
    for (const f of feedbackStore) {
      byCategory[f.category] = (byCategory[f.category] || 0) + 1
      if (f.emotion) byEmotion[f.emotion] = (byEmotion[f.emotion] || 0) + 1
    }
    return ok({
      total: feedbackStore.length,
      byCategory,
      byEmotion,
      avgHandleHours: 18.4,
    })
  }),
]
