import { HttpResponse, delay, http as mswHttp } from 'msw'
import type {
  Emotion,
  FeedbackComment,
  FeedbackImage,
  FeedbackSquareItem,
  FeedbackStatus,
} from '@/api/types'
import {
  ADMIN_CREDENTIALS,
  DRAFTS,
  MOCK_CONFLICT_PHONE,
  MOCK_CONFLICT_STUDENT_NO,
  MOCK_STUDENT_ID,
  TAG_SEED,
  commentStore,
  feedbackStore,
  mockIdentity,
  persistMockData,
  replyStore,
  urgedFeedbackIds,
  type MockComment,
} from './seed'

/** 模拟后端契约：HTTP 状态码与 body.code 一致 */
function ok<T>(data: T) {
  return HttpResponse.json({ code: 0, message: 'ok', data, timestamp: Date.now() })
}

function bizFail(code: number, message: string, retryAfter?: number) {
  const init: ResponseInit = { status: code }
  if (retryAfter) init.headers = { 'Retry-After': String(retryAfter) }
  return HttpResponse.json({ code, message, data: null, timestamp: Date.now() }, init)
}

function authorized(request: Request, realm: 'student' | 'admin'): boolean {
  const auth = request.headers.get('Authorization') || ''
  return auth.startsWith(`Bearer ${realm}-`)
}

function find(id: string | readonly string[] | undefined) {
  return feedbackStore.find((f) => String(f.id) === String(id))
}

function b64(value: object): string {
  return btoa(JSON.stringify(value))
}

function tokens(realm: 'student' | 'admin') {
  const id = realm === 'student' ? MOCK_STUDENT_ID : 1
  return {
    token: `${realm}-${b64({ alg: 'none', typ: 'JWT' })}.${b64({ sub: String(id), type: realm.toUpperCase() })}.mock`,
    refreshToken: `${realm}-refresh-${Date.now()}`,
    type: realm.toUpperCase(),
  }
}

function pageResult<T>(rows: T[], url: URL) {
  const page = Math.max(1, Number(url.searchParams.get('page') || 1))
  const size = Math.max(1, Math.min(100, Number(url.searchParams.get('size') || 10)))
  const start = (page - 1) * size
  return {
    records: rows.slice(start, start + size),
    total: rows.length,
    page,
    size,
    pages: Math.ceil(rows.length / size),
  }
}

const INTERACTABLE: FeedbackStatus[] = ['PENDING', 'HANDLING', 'REPLIED']

// 登录安全演示状态：连续失败触发 429 + Retry-After（与后端一致，便于前端验证倒计时交互）
let mockVerifyFails = 0
let mockVerifyLockedUntil = 0
let mockAdminLoginFails = 0
let mockAdminLockedUntil = 0

function lockRemainingSeconds(lockedUntil: number): number {
  return Math.max(1, Math.ceil((lockedUntil - Date.now()) / 1000))
}

// ---- 演示账号状态（v1.3：手机号/邮箱 + 密码/验证码登录、换绑邮箱）----
interface MockAccountState {
  email: string
  phone: string
  password: string
}
const MOCK_ACCOUNT_KEY = 'cv.mock.account.v1'
const DEFAULT_MOCK_ACCOUNT: MockAccountState = {
  email: 'student@example.edu.cn',
  phone: '',
  password: '',
}

function loadMockAccount(): MockAccountState {
  try {
    const raw = localStorage.getItem(MOCK_ACCOUNT_KEY)
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<MockAccountState>
      return {
        email: typeof parsed.email === 'string' ? parsed.email : '',
        phone: typeof parsed.phone === 'string' ? parsed.phone : '',
        password: typeof parsed.password === 'string' ? parsed.password : '',
      }
    }
  } catch {
    // 忽略损坏的演示数据，回退默认账号
  }
  return { ...DEFAULT_MOCK_ACCOUNT }
}

function saveMockAccount(state: MockAccountState) {
  localStorage.setItem(MOCK_ACCOUNT_KEY, JSON.stringify(state))
}

function normalizeMockIdentifier(raw: string): { kind: 'phone' | 'email'; value: string } | null {
  const trimmed = (raw || '').trim()
  if (!trimmed) return null
  if (/^[+]?[0-9\s\-()]{5,20}$/.test(trimmed)) {
    let s = trimmed.replace(/[\s\-()]/g, '')
    if (s.startsWith('+86')) s = s.slice(3)
    else if (s.startsWith('86') && s.length === 13) s = s.slice(2)
    return /^1[3-9]\d{9}$/.test(s) ? { kind: 'phone', value: s } : null
  }
  const email = trimmed.toLowerCase()
  return email.length <= 254 && /^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(email)
    ? { kind: 'email', value: email }
    : null
}

function maskEmail(email: string): string {
  const at = email.indexOf('@')
  if (at <= 0) return email
  return `${email[0]}***${email.slice(at)}`
}

function maskPhone(phone: string): string {
  return phone.length >= 7 ? `${phone.slice(0, 3)}****${phone.slice(-4)}` : phone
}

function mockAccountVO(state: MockAccountState) {
  return {
    hasEmail: Boolean(state.email),
    emailMasked: state.email ? maskEmail(state.email) : null,
    hasPhone: Boolean(state.phone),
    phoneMasked: state.phone ? maskPhone(state.phone) : null,
    hasPassword: Boolean(state.password),
  }
}

/** 模拟不同标识对应独立账号：切换手机号/邮箱时重置该演示账号状态 */
function applyMockLogin(id: { kind: 'phone' | 'email'; value: string }): MockAccountState {
  const state = loadMockAccount()
  if (id.kind === 'phone') {
    if (state.phone !== id.value) {
      state.phone = id.value
      state.email = ''
      state.password = ''
    }
  } else if (state.email !== id.value) {
    state.email = id.value
    state.phone = ''
    state.password = ''
  }
  saveMockAccount(state)
  return state
}

let mockStudentPasswordFails = 0
let mockStudentPasswordLockedUntil = 0
const SQUARE_STATUSES: FeedbackStatus[] = ['PENDING', 'HANDLING', 'REPLIED', 'CLOSED', 'PUBLICITY']

const ALLOWED_TRANSITIONS: Record<FeedbackStatus, FeedbackStatus[]> = {
  PENDING: ['HANDLING', 'PUBLICITY'],
  HANDLING: ['REPLIED', 'PENDING', 'PUBLICITY'],
  REPLIED: ['CLOSED', 'HANDLING', 'PUBLICITY'],
  CLOSED: ['PENDING', 'PUBLICITY'],
  PUBLICITY: ['CLOSED', 'PENDING'],
  REJECTED: ['PENDING'],
  MERGED: [],
}

function isPublicityExpired(item: { status: FeedbackStatus; publicityUntil?: string | null }) {
  return (
    item.status === 'PUBLICITY' &&
    Boolean(item.publicityUntil) &&
    new Date(item.publicityUntil as string).getTime() <= Date.now()
  )
}

function isSquareVisible(item: {
  status: FeedbackStatus
  publicityUntil?: string | null
}): boolean {
  if (!SQUARE_STATUSES.includes(item.status)) return false
  return !isPublicityExpired(item)
}

function bindRequired(action: string) {
  return bizFail(403, `请先完成学号/姓名/手机身份绑定（手机号需短信验证）后再${action}`)
}

function toCommentVO(c: MockComment, viewer: 'student' | 'admin'): FeedbackComment {
  const mine =
    viewer === 'student'
      ? c.authorRole === 'STUDENT' && c.authorId === MOCK_STUDENT_ID
      : c.authorRole === 'ADMIN' && c.authorId === 1
  return {
    id: c.id,
    feedbackId: c.feedbackId,
    authorRole: c.authorRole,
    authorLabel: c.authorLabel,
    content: c.content,
    mine,
    createdAt: c.createdAt,
  }
}

function commentsFor(
  feedbackId: string | readonly string[] | undefined,
  viewer: 'student' | 'admin',
) {
  return commentStore
    .filter((c) => String(c.feedbackId) === String(feedbackId))
    .sort((a, b) => new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime())
    .map((c) => toCommentVO(c, viewer))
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
    const email = (body.email || '').trim().toLowerCase()
    if (!email || !/^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(email)) return bizFail(400, '邮箱格式不正确')
    return ok({ sent: true, cooldownSeconds: 60, devCode: '123456' })
  }),

  mswHttp.post('/api/v1/student/auth/verify-code', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { email?: string; code?: string }
    const email = (body.email || '').trim().toLowerCase()
    const code = (body.code || '').trim()
    if (!email || !/^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(email)) return bizFail(400, '邮箱格式不正确')
    const now = Date.now()
    if (now < mockVerifyLockedUntil) {
      return bizFail(429, '验证码错误次数过多，请稍后再试', lockRemainingSeconds(mockVerifyLockedUntil))
    }
    if (!/^\d{6}$/.test(code)) return bizFail(400, '验证码必须是 6 位数字')
    if (code !== '123456') {
      mockVerifyFails += 1
      if (mockVerifyFails >= 5) {
        mockVerifyFails = 0
        mockVerifyLockedUntil = now + 60_000
        return bizFail(429, '验证码错误次数过多，验证码已作废，请重新获取', 60)
      }
      return bizFail(400, '验证码错误')
    }
    mockVerifyFails = 0
    applyMockLogin({ kind: 'email', value: email })
    return ok(tokens('student'))
  }),

  // ---------- v1.3 手机号/邮箱 + 验证码/密码登录 ----------
  mswHttp.post('/api/v1/student/auth/login/code/send', async ({ request }) => {
    await delay(400)
    const body = (await request.json()) as { identifier?: string }
    const id = normalizeMockIdentifier(body.identifier || '')
    if (!id) return bizFail(400, '请输入正确的手机号或邮箱')
    return ok({
      sent: true,
      cooldownSeconds: 60,
      channel: id.kind === 'phone' ? 'sms' : 'email',
      devCode: '123456',
    })
  }),

  mswHttp.post('/api/v1/student/auth/login/code', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { identifier?: string; code?: string }
    const id = normalizeMockIdentifier(body.identifier || '')
    if (!id) return bizFail(400, '请输入正确的手机号或邮箱')
    const now = Date.now()
    if (now < mockVerifyLockedUntil) {
      return bizFail(429, '验证码错误次数过多，请稍后再试', lockRemainingSeconds(mockVerifyLockedUntil))
    }
    const code = (body.code || '').trim()
    if (!/^\d{6}$/.test(code)) return bizFail(400, '验证码必须是 6 位数字')
    if (code !== '123456') {
      mockVerifyFails += 1
      if (mockVerifyFails >= 5) {
        mockVerifyFails = 0
        mockVerifyLockedUntil = now + 60_000
        return bizFail(429, '验证码错误次数过多，验证码已作废，请重新获取', 60)
      }
      return bizFail(400, '验证码错误')
    }
    mockVerifyFails = 0
    applyMockLogin(id)
    return ok(tokens('student'))
  }),

  mswHttp.post('/api/v1/student/auth/register', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { identifier?: string; code?: string; password?: string }
    const id = normalizeMockIdentifier(body.identifier || '')
    if (!id) return bizFail(400, '请输入正确的手机号或邮箱')
    const code = (body.code || '').trim()
    if (!/^\d{6}$/.test(code)) return bizFail(400, '验证码必须是 6 位数字')
    if (code !== '123456') return bizFail(400, '验证码错误或已过期，请重新发送')
    const password = body.password || ''
    if (password.length < 8 || password.length > 64) {
      return bizFail(400, '密码需为 8-64 位，且同时包含字母和数字')
    }
    if (new TextEncoder().encode(password).length > 72) {
      return bizFail(400, '密码过长（UTF-8 编码不超过 72 字节）')
    }
    if (!/[A-Za-z]/.test(password) || !/\d/.test(password)) {
      return bizFail(400, '密码需同时包含字母和数字')
    }
    const state = loadMockAccount()
    const exists = id.kind === 'phone' ? state.phone === id.value : state.email === id.value
    if (exists) {
      return bizFail(
        409,
        id.kind === 'phone'
          ? '该手机号已注册或已绑定其他账号，请直接登录'
          : '该邮箱已注册，请直接登录',
      )
    }
    if (id.kind === 'phone') {
      state.phone = id.value
      state.email = ''
    } else {
      state.email = id.value
      state.phone = ''
    }
    state.password = password
    saveMockAccount(state)
    return ok(tokens('student'))
  }),

  mswHttp.post('/api/v1/student/auth/login/password', async ({ request }) => {
    await delay(500)
    const body = (await request.json()) as { identifier?: string; password?: string }
    const id = normalizeMockIdentifier(body.identifier || '')
    if (!id) return bizFail(400, '请输入正确的手机号或邮箱')
    const password = body.password || ''
    if (!password) return bizFail(401, '账号或密码错误')
    const now = Date.now()
    if (now < mockStudentPasswordLockedUntil) {
      return bizFail(
        429,
        '登录尝试过于频繁，请稍后再试',
        lockRemainingSeconds(mockStudentPasswordLockedUntil),
      )
    }
    const encodeBytes = (value: string) => new TextEncoder().encode(value).length
    const state = loadMockAccount()
    const identifierMatched =
      id.kind === 'phone' ? state.phone === id.value : state.email === id.value
    const failed =
      encodeBytes(password) > 72 || !identifierMatched || !state.password || state.password !== password
    if (failed) {
      mockStudentPasswordFails += 1
      if (mockStudentPasswordFails >= 5) {
        mockStudentPasswordFails = 0
        mockStudentPasswordLockedUntil = now + 60_000
        return bizFail(429, '登录尝试过于频繁，请稍后再试', 60)
      }
      return bizFail(401, '账号或密码错误')
    }
    mockStudentPasswordFails = 0
    saveMockAccount(state)
    return ok(tokens('student'))
  }),

  mswHttp.get('/api/v1/student/auth/account', async ({ request }) => {
    await delay(200)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    return ok(mockAccountVO(loadMockAccount()))
  }),

  mswHttp.post('/api/v1/student/auth/password', async ({ request }) => {
    await delay(350)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const body = (await request.json()) as { oldPassword?: string; newPassword?: string }
    const newPassword = body.newPassword || ''
    if (newPassword.length < 8 || newPassword.length > 64) {
      return bizFail(400, '密码需为 8-64 位，且同时包含字母和数字')
    }
    if (new TextEncoder().encode(newPassword).length > 72) {
      return bizFail(400, '密码过长（UTF-8 编码不超过 72 字节）')
    }
    if (!/[A-Za-z]/.test(newPassword) || !/\d/.test(newPassword)) {
      return bizFail(400, '密码需同时包含字母和数字')
    }
    const state = loadMockAccount()
    if (state.password) {
      if (!body.oldPassword) return bizFail(400, '请输入当前登录密码')
      if (body.oldPassword !== state.password) return bizFail(400, '当前登录密码不正确')
    }
    state.password = newPassword
    saveMockAccount(state)
    return ok(mockAccountVO(state))
  }),

  mswHttp.post('/api/v1/student/auth/email/send-code', async ({ request }) => {
    await delay(350)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const body = (await request.json()) as { email?: string }
    const email = (body.email || '').trim().toLowerCase()
    if (!/^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(email)) return bizFail(400, '邮箱格式不正确')
    const state = loadMockAccount()
    if (state.email === email) return bizFail(400, '新邮箱不能与当前邮箱相同')
    return ok({ sent: true, cooldownSeconds: 60, devCode: '123456' })
  }),

  mswHttp.post('/api/v1/student/auth/email/change', async ({ request }) => {
    await delay(400)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const body = (await request.json()) as { email?: string; code?: string }
    const email = (body.email || '').trim().toLowerCase()
    if (!/^[\w.+-]+@[\w-]+(\.[\w.]+)+$/.test(email)) return bizFail(400, '邮箱格式不正确')
    const state = loadMockAccount()
    if (state.email === email) return bizFail(400, '新邮箱不能与当前邮箱相同')
    if ((body.code || '').trim() !== '123456') return bizFail(400, '验证码错误或已过期，请重新发送')
    state.email = email
    saveMockAccount(state)
    return ok(mockAccountVO(state))
  }),

  mswHttp.post('/api/v1/student/auth/logout', async ({ request }) => {
    await delay(150)
    if (!authorized(request, 'student')) return bizFail(401, '登录已失效，请重新登录')
    return ok(null)
  }),

  mswHttp.post('/api/v1/student/auth/refresh-token', async ({ request }) => {
    await delay(200)
    const body = (await request.json()) as { refreshToken?: string }
    if (!body.refreshToken?.startsWith('student-')) return bizFail(401, 'refreshToken 无效')
    return ok(tokens('student'))
  }),

  // ---------- 学生身份绑定 ----------
  mswHttp.get('/api/v1/student/auth/identity', async ({ request }) => {
    await delay(250)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const bound = mockIdentity.bound
    return ok({
      bound,
      studentNoBound: bound,
      nameBound: bound,
      phoneBound: bound,
      displayCode: bound ? mockIdentity.displayCode : null,
      boundAt: bound ? mockIdentity.boundAt : null,
    })
  }),

  mswHttp.post('/api/v1/student/auth/sms/send-code', async ({ request }) => {
    await delay(400)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (mockIdentity.bound) return bizFail(400, '已完成身份绑定，无需重复验证')
    const body = (await request.json()) as { phone?: string }
    const phone = (body.phone || '').replace(/[\s\-()]/g, '').replace(/^(\+86|86)/, '')
    if (!/^1[3-9]\d{9}$/.test(phone)) return bizFail(400, '手机号格式不正确')
    return ok({ sent: true, cooldownSeconds: 60, devCode: '123456' })
  }),

  mswHttp.post('/api/v1/student/auth/identity/bind', async ({ request }) => {
    await delay(500)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (mockIdentity.bound) return bizFail(400, '已完成身份绑定，不可重复绑定')
    const body = (await request.json()) as {
      studentNo?: string
      name?: string
      phone?: string
      code?: string
    }
    const studentNo = (body.studentNo || '').trim().toUpperCase()
    const phone = (body.phone || '').replace(/[\s\-()]/g, '').replace(/^(\+86|86)/, '')
    if (!/^[0-9A-Za-z_-]{4,32}$/.test(studentNo)) return bizFail(400, '学号格式不正确')
    if (!/^[\u4e00-\u9fa5a-zA-Z·•]{2,30}$/.test((body.name || '').trim())) {
      return bizFail(400, '姓名格式不正确')
    }
    if (!/^1[3-9]\d{9}$/.test(phone)) return bizFail(400, '手机号格式不正确')
    if (!/^\d{6}$/.test(body.code || '')) return bizFail(400, '验证码必须是 6 位数字')
    if (body.code !== '123456') return bizFail(400, '验证码错误或已过期')
    if (studentNo === MOCK_CONFLICT_STUDENT_NO) return bizFail(409, '该学号已绑定其他账号')
    if (phone === MOCK_CONFLICT_PHONE) return bizFail(409, '该手机号已绑定其他账号')
    mockIdentity.bound = true
    mockIdentity.boundAt = new Date().toISOString()
    mockIdentity.displayCode = 'CV-AB12CD'
    return ok({
      bound: true,
      studentNoBound: true,
      nameBound: true,
      phoneBound: true,
      displayCode: mockIdentity.displayCode,
      boundAt: mockIdentity.boundAt,
    })
  }),

  // ---------- 学生端意见 ----------
  mswHttp.post('/api/v1/student/feedback', async ({ request }) => {
    await delay(600)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (!mockIdentity.bound) return bindRequired('提交')
    const body = (await request.json()) as { title: string; content: string; tagId?: number }
    const duplicate = feedbackStore.some(
      (f) => f.title === body.title && f.content === body.content && f.studentId === MOCK_STUDENT_ID,
    )
    if (duplicate) return bizFail(400, '相同内容已提交，请勿重复提交')
    const id = Math.max(...feedbackStore.map((f) => f.id)) + 1
    const now = new Date().toISOString()
    const item = {
      id,
      studentId: MOCK_STUDENT_ID,
      title: body.title,
      content: body.content,
      tagId: body.tagId ?? null,
      emotion: 'NEUTRAL' as const,
      emotionScore: 0.5,
      status: 'PENDING' as const,
      aiConfidence: 0.71,
      urgeCount: 0,
      commentCount: 0,
      createdAt: now,
      updatedAt: now,
      images: [],
    }
    feedbackStore.unshift(item)
    persistMockData()
    return ok(item)
  }),

  mswHttp.get('/api/v1/student/feedback/mine', async ({ request }) => {
    await delay(350)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const rows = feedbackStore.filter((f) => f.studentId === MOCK_STUDENT_ID)
    return ok(pageResult(rows, new URL(request.url)))
  }),

  mswHttp.get('/api/v1/student/feedback/square', async ({ request }) => {
    await delay(350)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const url = new URL(request.url)
    const tagId = url.searchParams.get('tagId') || ''
    const statusParam = (url.searchParams.get('status') || '').toUpperCase()
    const sort = (url.searchParams.get('sort') || 'hot').toLowerCase()
    if (!['hot', 'latest'].includes(sort)) return bizFail(400, '排序方式仅支持 hot 或 latest')
    if (statusParam && !SQUARE_STATUSES.includes(statusParam as FeedbackStatus)) {
      return bizFail(400, '无效的意见状态筛选')
    }
    let rows = feedbackStore.filter((f) => isSquareVisible(f))
    if (tagId) rows = rows.filter((f) => String(f.tagId) === tagId)
    if (statusParam) rows = rows.filter((f) => f.status === statusParam)
    if (sort === 'latest') {
      rows.sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime())
    } else {
      rows.sort(
        (a, b) =>
          (b.urgeCount ?? 0) - (a.urgeCount ?? 0) ||
          (b.commentCount ?? 0) - (a.commentCount ?? 0) ||
          new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime(),
      )
    }
    const items: FeedbackSquareItem[] = rows.map((f) => ({
      ...f,
      urgedByMe: urgedFeedbackIds.has(f.id),
      mine: f.studentId === MOCK_STUDENT_ID,
    }))
    return ok(pageResult(items, url))
  }),

  mswHttp.get('/api/v1/student/feedback/:id', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.studentId !== MOCK_STUDENT_ID && !isSquareVisible(item)) {
      return bizFail(403, '无权查看他人意见')
    }
    return ok(item)
  }),

  mswHttp.get('/api/v1/student/feedback/:id/replies', async ({ request, params }) => {
    await delay(250)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.studentId !== MOCK_STUDENT_ID && !isSquareVisible(item)) {
      return bizFail(403, '无权查看他人意见')
    }
    return ok(replyStore.filter((r) => String(r.feedbackId) === String(params.id)))
  }),

  mswHttp.post('/api/v1/student/feedback/:id/reply', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (!mockIdentity.bound) return bindRequired('补充信息')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.studentId !== MOCK_STUDENT_ID) return bizFail(403, '无权补充他人意见')
    if (item.status !== 'REPLIED') return bizFail(400, '仅已回复的意见可补充信息')
    const body = (await request.json()) as { content: string }
    if (!body.content?.trim() || body.content.length > 1000) return bizFail(400, '回复内容不能为空且不超过 1000 字')
    replyStore.push({
      id: Date.now(),
      feedbackId: item.id,
      senderRole: 'STUDENT',
      replyContent: body.content,
      replyType: 'MANUAL',
      createdAt: new Date().toISOString(),
    })
    item.status = 'HANDLING'
    item.updatedAt = new Date().toISOString()
    persistMockData()
    return ok(null)
  }),

  mswHttp.post('/api/v1/student/feedback/:id/urge', async ({ request, params }) => {
    await delay(350)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (!mockIdentity.bound) return bindRequired('代催')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.studentId === MOCK_STUDENT_ID) return bizFail(400, '不能代催自己的意见')
    if (!INTERACTABLE.includes(item.status)) return bizFail(400, '当前状态不支持该操作')
    if (urgedFeedbackIds.has(item.id)) return bizFail(400, '您已代催过该意见')
    urgedFeedbackIds.add(item.id)
    item.urgeCount = (item.urgeCount ?? 0) + 1
    persistMockData()
    return ok({ feedbackId: item.id, urgeCount: item.urgeCount, urged: true })
  }),

  mswHttp.get('/api/v1/student/feedback/:id/comments', async ({ request, params }) => {
    await delay(250)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (!isSquareVisible(item)) return bizFail(404, '意见不存在或未公开展示')
    return ok(pageResult(commentsFor(params.id, 'student'), new URL(request.url)))
  }),

  mswHttp.post('/api/v1/student/feedback/:id/comments', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (!mockIdentity.bound) return bindRequired('评论')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (!INTERACTABLE.includes(item.status)) return bizFail(400, '当前状态不支持该操作')
    const body = (await request.json()) as { content?: string }
    const content = (body.content || '').trim()
    if (!content) return bizFail(400, '评论内容必填')
    if (content.length > 500) return bizFail(400, '评论内容不超过 500 字')
    const row: MockComment = {
      id: Date.now(),
      feedbackId: item.id,
      authorRole: 'STUDENT',
      authorId: MOCK_STUDENT_ID,
      authorLabel: '匿名同学#0001',
      content,
      createdAt: new Date().toISOString(),
    }
    commentStore.push(row)
    item.commentCount = (item.commentCount ?? 0) + 1
    persistMockData()
    return ok(toCommentVO(row, 'student'))
  }),

  mswHttp.delete('/api/v1/student/feedback/:id/comments/:commentId', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    const idx = commentStore.findIndex(
      (c) => String(c.id) === String(params.commentId) && String(c.feedbackId) === String(params.id),
    )
    if (!item || idx < 0) return bizFail(404, '评论不存在')
    const c = commentStore[idx]
    if (c.authorRole !== 'STUDENT' || c.authorId !== MOCK_STUDENT_ID) {
      return bizFail(403, '无权删除他人评论')
    }
    commentStore.splice(idx, 1)
    item.commentCount = Math.max(0, (item.commentCount ?? 0) - 1)
    persistMockData()
    return ok(null)
  }),

  mswHttp.post('/api/v1/student/feedback/:id/upload', async ({ request, params }) => {
    await delay(500)
    if (!authorized(request, 'student')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.studentId !== MOCK_STUDENT_ID) return bizFail(403, '无权为他人的意见上传图片')
    if ((item.images?.length ?? 0) >= 5) return bizFail(400, '每条意见最多上传 5 张图片')
    const image: FeedbackImage = {
      id: Date.now(),
      fileName: 'screenshot.png',
      fileSize: 1024,
      mimeType: 'image/png',
      url: 'data:image/svg+xml;utf8,<svg xmlns="http://www.w3.org/2000/svg" width="320" height="240"><rect width="320" height="240" fill="%23e8e4da"/><text x="160" y="128" text-anchor="middle" fill="%23555" font-size="16">mock image</text></svg>',
      createdAt: new Date().toISOString(),
    }
    item.images = [...(item.images ?? []), image]
    persistMockData()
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
    const body = (await request.json()) as { username?: string; password?: string }
    const username = (body.username || '').trim()
    const password = body.password || ''
    const now = Date.now()
    if (now < mockAdminLockedUntil) {
      return bizFail(429, '登录尝试过于频繁，请稍后再试', lockRemainingSeconds(mockAdminLockedUntil))
    }
    if (!username || !password) return bizFail(400, '账号和密码必填')
    if (username.length > 64 || new TextEncoder().encode(password).length > 72) {
      return bizFail(400, '输入超出长度限制')
    }
    if (username !== ADMIN_CREDENTIALS.username || password !== ADMIN_CREDENTIALS.password) {
      mockAdminLoginFails += 1
      if (mockAdminLoginFails >= 5) {
        mockAdminLoginFails = 0
        mockAdminLockedUntil = now + 60_000
        return bizFail(429, '登录尝试过于频繁，请稍后再试', 60)
      }
      return bizFail(401, '账号或密码错误')
    }
    mockAdminLoginFails = 0
    return ok(tokens('admin'))
  }),

  mswHttp.post('/api/v1/admin/auth/logout', async ({ request }) => {
    await delay(150)
    if (!authorized(request, 'admin')) return bizFail(401, '登录已失效，请重新登录')
    return ok(null)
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
    const tagId = url.searchParams.get('tagId') || ''
    const status = url.searchParams.get('status') || ''
    const emotion = url.searchParams.get('emotion') || ''

    let rows = [...feedbackStore]
    if (tagId) rows = rows.filter((f) => String(f.tagId) === tagId)
    if (status) rows = rows.filter((f) => f.status === status)
    if (emotion) rows = rows.filter((f) => f.emotion === emotion)
    rows.sort(
      (a, b) =>
        (b.urgeCount ?? 0) - (a.urgeCount ?? 0) ||
        String(a.emotion).localeCompare(String(b.emotion)) ||
        new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime(),
    )
    return ok(pageResult(rows, url))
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
      .filter(
        (f) =>
          f.id !== item.id &&
          f.tagId === item.tagId &&
          ['PENDING', 'HANDLING'].includes(f.status),
      )
      .slice(0, 3)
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
    persistMockData()
    return ok(null)
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/emotion', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const body = (await request.json()) as { emotion: Emotion }
    item.emotion = body.emotion
    persistMockData()
    return ok(null)
  }),

  mswHttp.put('/api/v1/admin/feedback/:id/status', async ({ request, params }) => {
    await delay(350)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const body = (await request.json()) as { targetStatus: FeedbackStatus; reason?: string }
    if (!ALLOWED_TRANSITIONS[item.status]?.includes(body.targetStatus)) {
      return bizFail(400, `非法状态流转: ${item.status} -> ${body.targetStatus}`)
    }
    item.status = body.targetStatus
    if (body.targetStatus === 'PUBLICITY') {
      const now = Date.now()
      item.publicityStartAt = new Date(now).toISOString()
      item.publicityUntil = new Date(now + 7 * 24 * 3600_000).toISOString()
      item.revokedAt = new Date(now).toISOString()
      item.revokeReason = body.reason?.trim() || null
    }
    item.updatedAt = new Date().toISOString()
    persistMockData()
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
    persistMockData()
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
    persistMockData()
    return ok(null)
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/revoke', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    if (item.status === 'PUBLICITY') return bizFail(400, '该意见已处于公示期')
    if (!['PENDING', 'HANDLING', 'REPLIED', 'CLOSED'].includes(item.status)) {
      return bizFail(400, `非法状态流转: ${item.status} -> PUBLICITY`)
    }
    const body = (await request.json()) as { reason?: string }
    if ((body.reason || '').trim().length > 200) return bizFail(400, '撤销原因不超过 200 字')
    const now = Date.now()
    item.status = 'PUBLICITY'
    item.publicityStartAt = new Date(now).toISOString()
    item.publicityUntil = new Date(now + 7 * 24 * 3600_000).toISOString()
    item.revokedAt = new Date(now).toISOString()
    item.revokeReason = body.reason?.trim() || null
    item.updatedAt = new Date(now).toISOString()
    persistMockData()
    return ok(null)
  }),

  // ---------- 管理端评论 ----------
  mswHttp.get('/api/v1/admin/feedback/:id/comments', async ({ request, params }) => {
    await delay(250)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    if (!find(params.id)) return bizFail(404, '意见不存在')
    return ok(pageResult(commentsFor(params.id, 'admin'), new URL(request.url)))
  }),

  mswHttp.post('/api/v1/admin/feedback/:id/comments', async ({ request, params }) => {
    await delay(400)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    if (!item) return bizFail(404, '意见不存在')
    const body = (await request.json()) as { content?: string }
    const content = (body.content || '').trim()
    if (!content) return bizFail(400, '评论内容必填')
    if (content.length > 500) return bizFail(400, '评论内容不超过 500 字')
    const row: MockComment = {
      id: Date.now(),
      feedbackId: item.id,
      authorRole: 'ADMIN',
      authorId: 1,
      authorLabel: '管理员',
      content,
      createdAt: new Date().toISOString(),
    }
    commentStore.push(row)
    item.commentCount = (item.commentCount ?? 0) + 1
    persistMockData()
    return ok(toCommentVO(row, 'admin'))
  }),

  mswHttp.delete('/api/v1/admin/feedback/:id/comments/:commentId', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const item = find(params.id)
    const idx = commentStore.findIndex(
      (c) => String(c.id) === String(params.commentId) && String(c.feedbackId) === String(params.id),
    )
    if (!item || idx < 0) return bizFail(404, '评论不存在')
    commentStore.splice(idx, 1)
    item.commentCount = Math.max(0, (item.commentCount ?? 0) - 1)
    persistMockData()
    return ok(null)
  }),

  // ---------- 管理端学生治理 ----------
  mswHttp.put('/api/v1/admin/students/:id/unban', async ({ request, params }) => {
    await delay(300)
    if (!authorized(request, 'admin')) return bizFail(401, '缺少或格式错误的 Authorization 头')
    const sid = Number(params.id)
    if (![1, 2, 3].includes(sid)) return bizFail(404, '学生账号不存在')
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
      PUBLICITY: 0,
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
