import axios, {
  type AxiosInstance,
  type AxiosRequestConfig,
  type InternalAxiosRequestConfig,
} from 'axios'
import type { ApiResult, TokenResult } from './types'
import { EP } from './endpoints'

export type Realm = 'student' | 'admin'

const TOKEN_KEY: Record<Realm, string> = {
  student: 'cv.student.token',
  admin: 'cv.admin.token',
}

const REFRESH_URL: Record<Realm, string> = {
  student: EP.student.refreshToken,
  admin: EP.admin.refreshToken,
}

export function getToken(realm: Realm): string | null {
  return localStorage.getItem(TOKEN_KEY[realm])
}

export function setToken(realm: Realm, token: string): void {
  localStorage.setItem(TOKEN_KEY[realm], token)
}

export function clearToken(realm: Realm): void {
  localStorage.removeItem(TOKEN_KEY[realm])
}

export class ApiError extends Error {
  code: number
  status: number

  constructor(message: string, code: number, status: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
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

  const task = (async () => {
    const res = await axios.post<ApiResult<TokenResult>>(REFRESH_URL[realm], null, {
      headers: { Authorization: `Bearer ${getToken(realm) ?? ''}` },
      timeout: 8000,
    })
    const body = res.data
    if (!body || body.code !== 0 || !body.data?.token) {
      throw new ApiError(body?.message || '登录已过期', body?.code ?? 401, 401)
    }
    setToken(realm, body.data.token)
    return body.data.token
  })()

  refreshing[realm] = task
  try {
    return await task
  } finally {
    refreshing[realm] = null
  }
}

type RetriableConfig = InternalAxiosRequestConfig & { _retried?: boolean }

function createClient(realm: Realm): AxiosInstance {
  const instance = axios.create({ timeout: 15000 })

  instance.interceptors.request.use((config) => {
    const token = getToken(realm)
    if (token) config.headers.Authorization = `Bearer ${token}`
    return config
  })

  instance.interceptors.response.use(
    (res) => res,
    async (error) => {
      const status = error?.response?.status
      const config = error?.config as RetriableConfig | undefined

      if (status === 401 && config && !config._retried) {
        config._retried = true
        if (getToken(realm)) {
          try {
            const fresh = await refresh(realm)
            config.headers.Authorization = `Bearer ${fresh}`
            return instance.request(config)
          } catch {
            // 刷新失败，按登录失效处理
          }
        }
        clearToken(realm)
        notifyExpired()
        return Promise.reject(error)
      }

      if (status === 401) {
        clearToken(realm)
        notifyExpired()
      }
      return Promise.reject(error)
    },
  )

  return instance
}

export const studentHttp = createClient('student')
export const adminHttp = createClient('admin')

function normalizeError(error: unknown): ApiError {
  const e = error as { response?: { status?: number; data?: { message?: string } }; message?: string }
  const status = e?.response?.status ?? 0
  const serverMessage = e?.response?.data?.message
  if (status === 0) return new ApiError('没能连上服务器，检查网络后重试。', -1, 0)
  if (status === 401) return new ApiError('登录已过期，请重新登录。', 401, 401)
  return new ApiError(serverMessage || `请求失败（${status}）`, status, status)
}

async function request<T>(
  client: AxiosInstance,
  config: AxiosRequestConfig,
): Promise<T> {
  try {
    const res = await client.request<ApiResult<T>>(config)
    const body = res.data
    if (body && typeof body === 'object' && typeof body.code === 'number') {
      if (body.code !== 0) throw new ApiError(body.message || '请求失败', body.code, res.status)
      return body.data
    }
    return body as unknown as T
  } catch (error) {
    if (error instanceof ApiError) throw error
    throw normalizeError(error)
  }
}

export const http = {
  get<T>(client: AxiosInstance, url: string, params?: Record<string, unknown>) {
    return request<T>(client, { method: 'GET', url, params })
  },
  post<T>(client: AxiosInstance, url: string, data?: unknown) {
    return request<T>(client, { method: 'POST', url, data })
  },
  put<T>(client: AxiosInstance, url: string, data?: unknown) {
    return request<T>(client, { method: 'PUT', url, data })
  },
}
