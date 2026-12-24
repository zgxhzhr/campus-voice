import axios, { type AxiosRequestConfig } from 'axios'
import type { ApiResult, TokenResult } from './types'
import { EP } from './endpoints'

export type Realm = 'student' | 'admin'

const ACCESS_KEY: Record<Realm, string> = {
  student: 'cv.student.token',
  admin: 'cv.admin.token',
}
const REFRESH_KEY: Record<Realm, string> = {
  student: 'cv.student.refresh',
  admin: 'cv.admin.refresh',
}
const REFRESH_URL: Record<Realm, string> = {
  student: EP.student.refreshToken,
  admin: EP.admin.refreshToken,
}

export function getToken(realm: Realm): string | null {
  return localStorage.getItem(ACCESS_KEY[realm])
}

export function getRefreshToken(realm: Realm): string | null {
  return localStorage.getItem(REFRESH_KEY[realm])
}

export function setTokens(realm: Realm, token: string, refreshToken: string): void {
  localStorage.setItem(ACCESS_KEY[realm], token)
  if (refreshToken) localStorage.setItem(REFRESH_KEY[realm], refreshToken)
}

export function clearTokens(realm: Realm): void {
  localStorage.removeItem(ACCESS_KEY[realm])
  localStorage.removeItem(REFRESH_KEY[realm])
}

function isMockMode(): boolean {
  return Boolean(import.meta.env.DEV) && import.meta.env.VITE_USE_MOCK !== 'false'
}

function decodeJwtPayload(token: string): Record<string, unknown> | null {
  try {
    const parts = token.split('.')
    if (parts.length < 2) return null
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=')
    return JSON.parse(atob(padded)) as Record<string, unknown>
  } catch {
    return null
  }
}

/**
 * 启动/进入页面前校验本地 access token 是否仍可用：
 * - mock 模式校验收到的模拟 token 前缀（清掉混入的真实 JWT 或旧格式 token）；
 * - 真实模式解析 JWT exp/type，提前清理已过期或域不匹配的 token，避免带着失效 token 连续打出 401。
 */
export function isTokenUsable(realm: Realm, token: string | null): boolean {
  if (!token) return false
  if (isMockMode()) return token.startsWith(`${realm}-`)
  const payload = decodeJwtPayload(token)
  if (!payload) return false
  const expectedType = realm === 'student' ? 'STUDENT' : 'ADMIN'
  if (payload.type !== expectedType) return false
  const exp = Number(payload.exp)
  return Number.isFinite(exp) && exp * 1000 > Date.now() + 5000
}

/** refresh token 是否值得发起续期（避免明显失效/跨模式 token 也去请求 refresh-token 产生 401） */
export function isRefreshTokenUsable(realm: Realm, token: string | null): boolean {
  if (!token) return false
  if (isMockMode()) return token.startsWith(`${realm}-refresh-`)
  const payload = decodeJwtPayload(token)
  if (!payload || payload.type !== 'REFRESH') return false
  const expectedType = realm === 'student' ? 'STUDENT' : 'ADMIN'
  if (payload.realType !== expectedType) return false
  const exp = Number(payload.exp)
  return Number.isFinite(exp) && exp * 1000 > Date.now() + 5000
}

export class ApiError extends Error {
  code: number
  retryAfter?: number

  constructor(message: string, code: number, retryAfter?: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.retryAfter = retryAfter
  }
}

/** 解析 429 响应头 Retry-After（秒）；跨域直连时后端已通过 CORS exposedHeaders 暴露 */
function parseRetryAfter(headers: unknown): number | undefined {
  if (!headers || typeof headers !== 'object') return undefined
  const h = headers as Record<string, unknown> & { get?: (name: string) => unknown }
  let raw: unknown = typeof h.get === 'function' ? h.get('retry-after') : undefined
  if (raw == null) raw = h['retry-after'] ?? h['Retry-After']
  if (raw == null) return undefined
  const value = Array.isArray(raw) ? raw[0] : raw
  const n = Number(value)
  return Number.isFinite(n) && n > 0 ? n : undefined
}

function notifyExpired() {
  window.dispatchEvent(new CustomEvent('cv:auth-expired'))
}

/** 登录/验证码/刷新等认证接口本身不参与自动续期，避免密码错误(401)被当作 token 过期覆盖提示 */
function isAuthRequest(url?: string): boolean {
  if (!url) return false
  return /\/auth\/(login(\/code(\/send)?|\/password)?|register|send-code|verify-code|refresh-token)$/.test(url)
}

/** 同一 realm 的并发 401 只发一次 refresh */
const refreshing: Record<Realm, Promise<string> | null> = { student: null, admin: null }

async function refresh(realm: Realm): Promise<string> {
  const inFlight = refreshing[realm]
  if (inFlight) return inFlight

  const refreshToken = getRefreshToken(realm)
  if (!refreshToken) throw new ApiError('没有可用的刷新令牌', 401)
  if (!isRefreshTokenUsable(realm, refreshToken)) throw new ApiError('登录已过期，请重新登录', 401)

  const task = (async () => {
    const res = await axios.post<ApiResult<TokenResult>>(
      REFRESH_URL[realm],
      { refreshToken },
      { timeout: 8000 },
    )
    const body = res.data
    if (!body || body.code !== 0 || !body.data?.token) {
      throw new ApiError(body?.message || '登录已过期', body?.code ?? 401)
    }
    setTokens(realm, body.data.token, body.data.refreshToken)
    return body.data.token
  })()

  refreshing[realm] = task
  try {
    return await task
  } finally {
    refreshing[realm] = null
  }
}

/**
 * 后端契约：HTTP 状态码与 body.code 一致（错误不再统一返回 HTTP 200）。
 * 成功/失败同时依据 HTTP 状态与 body.code 判定：
 * - 认证接口（登录/验证码/刷新）失败不触发自动续期，直接透出服务端 message；
 * - 业务接口 HTTP 401：有 refreshToken 时静默续期一次并重放；续期失败或重放仍 401 则清 token 并广播过期；
 * - 400/403/404/405/413/415/429/500/503 优先展示服务端 message。
 */
async function request<T>(
  client: ReturnType<typeof axios.create>,
  config: AxiosRequestConfig,
  realm: Realm,
  retried = false,
): Promise<T> {
  const authRequest = isAuthRequest(config.url)
  let res
  try {
    res = await client.request<ApiResult<T>>(config)
  } catch (error) {
    const e = error as {
      response?: { status?: number; data?: { message?: string }; headers?: unknown }
      message?: string
    }
    if (!e?.response) throw new ApiError('没能连上服务器，检查网络后重试。', -1)
    const status = e.response.status ?? 0
    const serverMessage = e.response.data?.message
    const retryAfter = parseRetryAfter(e.response.headers)

    if (status === 401 && !authRequest) {
      if (!retried && isRefreshTokenUsable(realm, getRefreshToken(realm))) {
        let fresh: string | null = null
        try {
          fresh = await refresh(realm)
        } catch {
          fresh = null
        }
        if (fresh) {
          return request<T>(
            client,
            { ...config, headers: { ...(config.headers ?? {}), Authorization: `Bearer ${fresh}` } },
            realm,
            true,
          )
        }
      }
      clearTokens(realm)
      notifyExpired()
      throw new ApiError(serverMessage || '登录已过期，请重新登录', 401, retryAfter)
    }
    throw new ApiError(serverMessage || `请求失败（HTTP ${status}）`, status, retryAfter)
  }

  const body = res.data
  if (!body || typeof body.code !== 'number') return body as unknown as T
  if (body.code === 0) return body.data

  // 兼容 mock/旧后端仍以 HTTP 200 + body.code 表达错误的情况
  if (body.code === 401 && !authRequest) {
    if (!retried && isRefreshTokenUsable(realm, getRefreshToken(realm))) {
      let fresh: string | null = null
      try {
        fresh = await refresh(realm)
      } catch {
        fresh = null
      }
      if (fresh) {
        return request<T>(
          client,
          { ...config, headers: { ...(config.headers ?? {}), Authorization: `Bearer ${fresh}` } },
          realm,
          true,
        )
      }
    }
    clearTokens(realm)
    notifyExpired()
  }
  throw new ApiError(body.message || `请求失败（${body.code}）`, body.code)
}

function createApi(realm: Realm) {
  const client = axios.create({ timeout: 15000 })
  client.interceptors.request.use((config) => {
    const token = getToken(realm)
    if (token) config.headers.Authorization = `Bearer ${token}`
    return config
  })

  return {
    get: <T>(url: string, params?: Record<string, unknown>) =>
      request<T>(client, { method: 'GET', url, params }, realm),
    post: <T>(url: string, data?: unknown) =>
      request<T>(client, { method: 'POST', url, data }, realm),
    put: <T>(url: string, data?: unknown) =>
      request<T>(client, { method: 'PUT', url, data }, realm),
    postForm: <T>(url: string, form: FormData) =>
      request<T>(client, { method: 'POST', url, data: form }, realm),
    del: <T>(url: string) =>
      request<T>(client, { method: 'DELETE', url }, realm),
  }
}

export const studentHttp = createApi('student')
export const adminHttp = createApi('admin')
