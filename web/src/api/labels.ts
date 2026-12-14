import type { Emotion, FeedbackStatus } from './types'

/** 状态文案：与后端契约 §四 的展示建议一致 */
export const STATUS_LABEL: Record<FeedbackStatus, string> = {
  PENDING: '待处理',
  HANDLING: '处理中',
  REPLIED: '已回复',
  CLOSED: '已关闭',
  REJECTED: '已驳回',
  MERGED: '已合并',
}

export const STATUS_COLOR: Record<FeedbackStatus, string> = {
  PENDING: 'var(--stamp-neutral)',
  HANDLING: 'var(--amber)',
  REPLIED: 'var(--indigo)',
  CLOSED: 'var(--moss)',
  REJECTED: 'var(--seal)',
  MERGED: 'var(--ink-faint)',
}

export const STATUS_OPTIONS: { value: FeedbackStatus; label: string }[] = (
  Object.keys(STATUS_LABEL) as FeedbackStatus[]
).map((value) => ({ value, label: STATUS_LABEL[value] }))

/** 分类：后端用 tagId 数字，名称以 data.sql 的 feedback_tag 为准 */
export const TAG_LABEL: Record<number, string> = {
  1: '教学',
  2: '后勤',
  3: '设施',
  4: '安全',
  5: '其他',
}

export const TAG_OPTIONS: { value: number; label: string }[] = [1, 2, 3, 4, 5].map((id) => ({
  value: id,
  label: TAG_LABEL[id],
}))

export function tagName(tagId: number | null | undefined): string {
  if (tagId == null) return '未分类'
  return TAG_LABEL[tagId] ?? `标签${tagId}`
}

export const EMOTION_LABEL: Record<Emotion, string> = {
  POSITIVE: '正面',
  NEGATIVE: '负面',
  NEUTRAL: '中性',
  UNCERTAIN: '不确定',
}

export const EMOTION_OPTIONS: { value: Emotion; label: string }[] = [
  { value: 'NEGATIVE', label: '负面' },
  { value: 'NEUTRAL', label: '中性' },
  { value: 'POSITIVE', label: '正面' },
  { value: 'UNCERTAIN', label: '不确定' },
]

export function emotionName(emotion: Emotion | null | undefined): string {
  if (!emotion) return '未判定'
  return EMOTION_LABEL[emotion] ?? emotion
}

/** 后端 LocalDateTime 序列化为 `2026-12-14T01:36:04`（无时区后缀），按本地时间解析 */
export function formatTime(value: string): string {
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) return value
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export function fromNow(value: string): string {
  const then = new Date(value).getTime()
  if (Number.isNaN(then)) return ''
  const diff = Date.now() - then
  const min = Math.floor(diff / 60000)
  if (min < 1) return '刚刚'
  if (min < 60) return `${min} 分钟前`
  const hour = Math.floor(min / 60)
  if (hour < 24) return `${hour} 小时前`
  const day = Math.floor(hour / 24)
  if (day < 30) return `${day} 天前`
  return formatTime(value).slice(0, 10)
}
