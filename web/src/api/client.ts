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

export class ApiError extends Error {
  code: number

  constructor(message: string, code: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }
}

function notifyExpired() {
  window.dispatchEvent(new CustomEvent('cv:auth-expired'))
}

/** 同一 realm 的并发 401 只发一次 refresh */
const refreshing: Record<Realm, Promise<string> | null> = { student: null, admin: null }

async function refresh(realm: Realm): Promise<string> {
  const inFlight = refreshing[realm]
  if (inFlight) return inFlight

  const refreshToken = getRefreshToken(realm)
  if (!refreshToken) throw new ApiError('没有可用的刷新令牌', 401)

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
 * 后端用 body.code 表达业务结果，HTTP 状态码不反映业务失败（含 401 也是 200）。
 * 这里按 code 判定成功/失败；HTTP 层错误（断网、网关 5xx）另行处理。
 *
 * 注：业务错误也返回 HTTP 200 是可争议的约定（见 docs/03 问题清单 A2），
 * 前端只消费现状，不代表认可。若后端改为真实状态码，本函数无需改动。
 */
async function request<T>(
  client: ReturnType<typeof axios.create>,
  config: AxiosRequestConfig,
  realm: Realm,
  retried = false,
): Promise<T> {
  let res
  try {
    res = await client.request<ApiResult<T>>(config)
  } catch (error) {
    const e = error as { response?: { status?: number }; message?: string }
    if (e?.response?.status === 401 && !retried && getRefreshToken(realm)) {
      try {
        const fresh = await refresh(realm)
        return await request<T>(
          client,
          { ...config, headers: { ...(config.headers ?? {}), Authorization: `Bearer ${fresh}` } },
          realm,
          true,
        )
      } catch {
        /* 落到下面统一处理 */
      }
    }
    if (!e?.response) throw new ApiError('没能连上服务器，检查网络后重试。', -1)
    throw new ApiError(`请求失败（HTTP ${e.response.status ?? 0}）`, e.response.status ?? 0)
  }

  const body = res.data
  if (!body || typeof body.code !== 'number') return body as unknown as T
  if (body.code === 0) return body.data

  if (body.code === 401 && !retried && getRefreshToken(realm)) {
    try {
      const fresh = await refresh(realm)
      return await request<T>(
        client,
        { ...config, headers: { ...(config.headers ?? {}), Authorization: `Bearer ${fresh}` } },
        realm,
        true,
      )
    } catch {
      /* 刷新失败，按登录失效处理 */
    }
  }

  if (body.code === 401) {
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
  }
}

export const studentHttp = createApi('student')
export const adminHttp = createApi('admin')
