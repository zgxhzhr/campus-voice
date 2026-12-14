import axios, { type AxiosInstance, type AxiosRequestConfig } from 'axios'
import type { ApiResult } from './types'

export type Realm = 'student' | 'admin'

const TOKEN_KEY: Record<Realm, string> = {
  student: 'cv.student.token',
  admin: 'cv.admin.token',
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

function createClient(realm: Realm): AxiosInstance {
  const instance = axios.create({ timeout: 15000 })

  instance.interceptors.request.use((config) => {
    const token = getToken(realm)
    if (token) config.headers.Authorization = `Bearer ${token}`
    return config
  })

  instance.interceptors.response.use(
    (res) => res,
    (error) => {
      if (error?.response?.status === 401) clearToken(realm)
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
