import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { clearTokens, getToken, setTokens } from '@/api/client'
import { adminApi, studentApi } from '@/api'
import type { IdentityBinding } from '@/api/types'

const EMAIL_KEY = 'cv.student.email'

export const useAuthStore = defineStore('auth', () => {
  const studentToken = ref<string | null>(getToken('student'))
  const adminToken = ref<string | null>(getToken('admin'))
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
    loginStudent,
    logoutStudent,
    loginAdmin,
    logoutAdmin,
  }
})
