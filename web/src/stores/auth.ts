import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { clearTokens, getToken, setTokens, isTokenUsable } from '@/api/client'
import { adminApi, studentApi } from '@/api'
import type { IdentityBinding } from '@/api/types'

const EMAIL_KEY = 'cv.student.email'

/** 启动时只接受仍可用的 token：清理旧格式/已过期 token，避免带失效凭证请求接口刷出一片 401 */
function readInitialToken(realm: 'student' | 'admin'): string | null {
  const token = getToken(realm)
  if (token && !isTokenUsable(realm, token)) {
    clearTokens(realm)
    return null
  }
  return token
}

export const useAuthStore = defineStore('auth', () => {
  const studentToken = ref<string | null>(readInitialToken('student'))
  const adminToken = ref<string | null>(readInitialToken('admin'))
  const studentEmail = ref<string>(localStorage.getItem(EMAIL_KEY) || '')
  const identity = ref<IdentityBinding | null>(null)
  let identityPromise: Promise<IdentityBinding> | null = null

  const studentReady = computed(() => Boolean(studentToken.value))
  const adminReady = computed(() => Boolean(adminToken.value))
  const identityBound = computed(() => Boolean(identity.value?.bound))

  /** 从学生 JWT 的 sub 读取当前用户 ID（用于判断广场详情是否为本人意见） */
  const studentUserId = computed<number | null>(() => {
    const token = studentToken.value
    if (!token) return null
    try {
      const parts = token.split('.')
      if (parts.length < 2) return null
      const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
      const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=')
      const payload = JSON.parse(atob(padded)) as { sub?: string | number }
      const id = Number(payload.sub)
      return Number.isFinite(id) ? id : null
    } catch {
      return null
    }
  })

  async function loadIdentity(force = false): Promise<IdentityBinding> {
    if (!studentToken.value) throw new Error('未登录')
    if (identity.value && !force) return identity.value
    if (identityPromise && !force) return identityPromise
    const tokenAtStart = studentToken.value
    identityPromise = studentApi
      .identity()
      .then((res) => {
        if (studentToken.value === tokenAtStart) identity.value = res
        return res
      })
      .finally(() => {
        identityPromise = null
      })
    return identityPromise
  }

  function setIdentity(value: IdentityBinding | null) {
    identity.value = value
  }

  /** 账号页换绑/绑定邮箱后同步当前登录邮箱展示 */
  function setStudentEmail(email: string) {
    studentEmail.value = email
    if (email) localStorage.setItem(EMAIL_KEY, email)
    else localStorage.removeItem(EMAIL_KEY)
  }

  function loginStudent(token: string, refreshToken: string, email: string) {
    setTokens('student', token, refreshToken)
    studentToken.value = token
    studentEmail.value = email
    identity.value = null
    identityPromise = null
    localStorage.setItem(EMAIL_KEY, email)
  }

  /** 学生登出：先通知服务端吊销会话（access/refresh 立即失效），失败也清理本地登录态 */
  async function logoutStudent(notifyServer = true) {
    const token = studentToken.value
    if (notifyServer && token) {
      try {
        await studentApi.logout()
      } catch {
        // 网络不可用或 token 已失效时本地登出仍需完成
      }
    }
    clearTokens('student')
    studentToken.value = null
    identity.value = null
    identityPromise = null
    studentEmail.value = ''
    localStorage.removeItem(EMAIL_KEY)
  }

  function loginAdmin(token: string, refreshToken: string) {
    setTokens('admin', token, refreshToken)
    adminToken.value = token
  }

  /** 管理员登出：服务端吊销当前会话后再清理本地 token */
  async function logoutAdmin(notifyServer = true) {
    const token = adminToken.value
    if (notifyServer && token) {
      try {
        await adminApi.logout()
      } catch {
        // 本地登出为主
      }
    }
    clearTokens('admin')
    adminToken.value = null
  }

  return {
    studentToken,
    adminToken,
    studentEmail,
    identity,
    studentReady,
    adminReady,
    identityBound,
    studentUserId,
    loadIdentity,
    setIdentity,
    setStudentEmail,
    loginStudent,
    logoutStudent,
    loginAdmin,
    logoutAdmin,
  }
})
