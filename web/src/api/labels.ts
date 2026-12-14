import type { Emotion, FeedbackCategory, FeedbackStatus } from './types'

export const STATUS_LABEL: Record<FeedbackStatus, string> = {
  PENDING: '待审核',
  HANDLING: '处理中',
  REPLIED: '已回复',
  CLOSED: '已归档',
  REJECTED: '已下架',
}

export const STATUS_COLOR: Record<FeedbackStatus, string> = {
  PENDING: 'var(--stamp-neutral)',
  HANDLING: 'var(--amber)',
  REPLIED: 'var(--indigo)',
  CLOSED: 'var(--moss)',
  REJECTED: 'var(--seal)',
}

export const CATEGORY_LABEL: Record<FeedbackCategory, string> = {
  TEACHING: '教学',
  LOGISTICS: '后勤',
  FACILITY: '设施',
  SAFETY: '安全',
  OTHER: '其他',
}

export const CATEGORY_OPTIONS: { value: FeedbackCategory; label: string }[] = [
  { value: 'TEACHING', label: '教学' },
  { value: 'LOGISTICS', label: '后勤' },
  { value: 'FACILITY', label: '设施' },
  { value: 'SAFETY', label: '安全' },
  { value: 'OTHER', label: '其他' },
]

export const EMOTION_LABEL: Record<Emotion, string> = {
  POSITIVE: '正面',
  NEUTRAL: '中性',
  NEGATIVE: '负面',
}

export const EMOTION_OPTIONS: { value: Emotion; label: string }[] = [
  { value: 'NEGATIVE', label: '负面' },
  { value: 'NEUTRAL', label: '中性' },
  { value: 'POSITIVE', label: '正面' },
]

export function formatTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export function fromNow(iso: string): string {
  const then = new Date(iso).getTime()
  if (Number.isNaN(then)) return ''
  const diff = Date.now() - then
  const min = Math.floor(diff / 60000)
  if (min < 1) return '刚刚'
  if (min < 60) return `${min} 分钟前`
  const hour = Math.floor(min / 60)
  if (hour < 24) return `${hour} 小时前`
  const day = Math.floor(hour / 24)
  if (day < 30) return `${day} 天前`
  return formatTime(iso).slice(0, 10)
}
