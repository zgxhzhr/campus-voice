/**
 * 登录后跳转目标白名单校验：仅允许站内绝对路径，阻断 `//evil.com`、`/\evil.com`、
 * 协议 URL 与跨端跳转（学生端不能跳到管理端，反之亦然）。
 */
export function safeRedirect(
  raw: unknown,
  fallback: string,
  allow?: (path: string) => boolean,
): string {
  if (typeof raw !== 'string') return fallback
  const value = raw.trim()
  if (!value.startsWith('/') || value.startsWith('//') || value.startsWith('/\\')) return fallback
  if (/[\r\n\t]/.test(value)) return fallback
  if (allow && !allow(value)) return fallback
  return value
}

/** 学生登录后允许回跳的站内路径（排除管理端与登录页本身） */
export function isStudentRedirect(path: string): boolean {
  return !path.startsWith('/admin') && !path.startsWith('/login')
}

/** 管理员登录后仅允许回跳管理端内部页面（排除登录页自身与任何站外地址） */
export function isAdminRedirect(path: string): boolean {
  if (path === '/admin') return true
  if (!path.startsWith('/admin/')) return false
  return !path.startsWith('/admin/login')
}
