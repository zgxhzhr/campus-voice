import { ref } from 'vue'
import { studentHttp } from './client'
import { EP } from './endpoints'
import type { Emotion, FeedbackStatus, TagOption } from './types'

/** 状态文案：与后端契约 §四 的展示建议一致 */
export const STATUS_LABEL: Record<FeedbackStatus, string> = {
  PENDING: '待处理',
  HANDLING: '处理中',
  REPLIED: '已回复',
  CLOSED: '已关闭',
  PUBLICITY: '公示中',
  REJECTED: '已失效',
  MERGED: '已合并',
}

export const STATUS_COLOR: Record<FeedbackStatus, string> = {
  PENDING: 'var(--stamp-neutral)',
  HANDLING: 'var(--amber)',
  REPLIED: 'var(--indigo)',
  CLOSED: 'var(--moss)',
  PUBLICITY: 'var(--plum)',
  REJECTED: 'var(--seal)',
  MERGED: 'var(--ink-faint)',
}

export const STATUS_OPTIONS: { value: FeedbackStatus; label: string }[] = (
  Object.keys(STATUS_LABEL) as FeedbackStatus[]
).map((value) => ({ value, label: STATUS_LABEL[value] }))

/** 意见广场可筛选的状态：不包含历史 REJECTED 与已合并 MERGED */
export const SQUARE_STATUS_OPTIONS: { value: FeedbackStatus; label: string }[] = (
  ['PENDING', 'HANDLING', 'REPLIED', 'CLOSED', 'PUBLICITY'] as FeedbackStatus[]
).map((value) => ({ value, label: STATUS_LABEL[value] }))

/** 分类兜底：接口失败或加载前使用；成功后由 GET /api/v1/tags 覆盖 */
const FALLBACK_TAGS: TagOption[] = [
  { id: 1, name: '教学', color: '#3B82F6' },
  { id: 2, name: '后勤', color: '#EFAA17' },
  { id: 3, name: '设施', color: '#27D2BF' },
  { id: 4, name: '安全', color: '#E8463A' },
  { id: 5, name: '其他', color: '#85FABF' },
]

export const tagOptions = ref<TagOption[]>(FALLBACK_TAGS)

let tagsLoaded = false
let loadingTags: Promise<void> | null = null

/** 初始化/刷新分类列表；失败时保留内置兜底，不阻断页面 */
export async function loadTags(force = false): Promise<void> {
  if (tagsLoaded && !force) return
  if (loadingTags && !force) return loadingTags
  loadingTags = (async () => {
    try {
      const list = await studentHttp.get<TagOption[]>(EP.tags)
      if (Array.isArray(list) && list.length > 0) {
        tagOptions.value = list
        tagsLoaded = true
      }
    } catch {
      // 保持兜底列表；下次进入页面再尝试
    } finally {
      loadingTags = null
    }
  })()
  return loadingTags
}

export function tagName(tagId: number | null | undefined): string {
  if (tagId == null) return '未分类'
  return tagOptions.value.find((t) => t.id === tagId)?.name ?? `标签${tagId}`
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
export function formatTime(value?: string | null): string {
  if (!value) return '—'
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
