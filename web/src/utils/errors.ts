import type { Router } from 'vue-router'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'

/** 统一错误文案：429 自动补充 Retry-After 秒数提示 */
export function errorMessage(e: unknown, fallback = '操作失败'): string {
  if (e instanceof ApiError) {
    const msg = e.message || fallback
    if (e.code === 429 && e.retryAfter && !msg.includes('秒')) {
      return `${msg}（约 ${e.retryAfter} 秒后可重试）`
    }
    return msg
  }
  return e instanceof Error ? e.message : fallback
}

/**
 * 学生端 403 统一引导：
 * - 未完成身份绑定 → 跳绑定页并带 redirect；
 * - 账号被封禁 → 清本地 token、登出并回登录页带 banned=1。
 * 注意：403 不会触发 401 的自动续期/清 token 逻辑（client.ts 中仅在 401 时处理）。
 */
export function handleStudentForbidden(e: unknown, router: Router): boolean {
  if (!(e instanceof ApiError) || e.code !== 403) return false
  const msg = e.message || ''
  if (msg.includes('身份绑定')) {
    void router.push({
      name: 'student-bind',
      query: { redirect: router.currentRoute.value.fullPath },
    })
    return true
  }
  if (msg.includes('封禁')) {
    void useAuthStore().logoutStudent(false)
    void router.push({ name: 'student-login', query: { banned: '1' } })
    return true
  }
  return false
}
