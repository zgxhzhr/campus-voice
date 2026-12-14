import type { Emotion, FeedbackCategory, FeedbackDetail, FeedbackStatus } from '@/api/types'

function hoursAgo(h: number): string {
  return new Date(Date.now() - h * 3600_000).toISOString()
}

interface SeedInput {
  id: number
  title: string
  content: string
  category: FeedbackCategory
  status: FeedbackStatus
  emotion?: Emotion
  hours: number
  confidence?: number
}

const INPUTS: SeedInput[] = [
  {
    id: 1,
    title: '三号宿舍楼热水器连续四天没有热水',
    content:
      '三号宿舍楼 5 层从周一开始就没有热水，晚上洗澡只能去一楼公共浴室，来回要十分钟。已经和宿管反映过一次，说在等维修，但四天过去了还是没有恢复。希望能给个明确的修复时间。',
    category: 'LOGISTICS',
    status: 'PENDING',
    emotion: 'NEGATIVE',
    hours: 3,
    confidence: 0.86,
  },
  {
    id: 2,
    title: '建议延长图书馆周末开放时间',
    content:
      '现在图书馆周末只开到下午五点，很多同学周末想在里面自习但被迫离开。如果能把周末延到晚上九点，应该能帮到不少人。',
    category: 'FACILITY',
    status: 'HANDLING',
    emotion: 'NEUTRAL',
    hours: 27,
    confidence: 0.74,
  },
  {
    id: 3,
    title: '食堂二楼饭菜里有异物',
    content:
      '今天中午在食堂二楼买的一份土豆丝里吃出一小段塑料绳，已经拍照。这不是第一次了，希望加强后厨卫生检查，并且给个说法。',
    category: 'LOGISTICS',
    status: 'PENDING',
    emotion: 'NEGATIVE',
    hours: 5,
    confidence: 0.91,
  },
  {
    id: 4,
    title: '教学楼 A 座的灯坏了很久没人修',
    content: '教学楼 A 座 302 教室靠窗的两盏灯不亮，晚上上晚课很影响看书，反映过两次了。',
    category: 'FACILITY',
    status: 'REPLIED',
    emotion: 'NEGATIVE',
    hours: 96,
    confidence: 0.8,
  },
  {
    id: 5,
    title: '希望增加体育课的分组人数',
    content: '羽毛球课一个班四十多个人只有六片场地，一节课真正能打的时间不到十五分钟。',
    category: 'TEACHING',
    status: 'REPLIED',
    emotion: 'NEGATIVE',
    hours: 140,
    confidence: 0.68,
  },
  {
    id: 6,
    title: '感谢宿管阿姨帮忙找回遗失的电脑',
    content: '上周在洗衣房落下了笔记本电脑，宿管阿姨帮忙收起来还联系了我，特别感谢。',
    category: 'OTHER',
    status: 'CLOSED',
    emotion: 'POSITIVE',
    hours: 200,
    confidence: 0.55,
  },
  {
    id: 7,
    title: '有人在走廊长期堆放杂物',
    content: '四号宿舍楼 3 层走廊尽头堆了很多纸箱和旧椅子，影响通行，消防通道也被挡住了。',
    category: 'SAFETY',
    status: 'HANDLING',
    emotion: 'NEGATIVE',
    hours: 48,
    confidence: 0.88,
  },
  {
    id: 8,
    title: '网络选修课平台频繁崩溃',
    content: '晚上八点到十点登选修课平台经常报错，作业提交不上，希望能扩容或者错峰。',
    category: 'TEACHING',
    status: 'PENDING',
    emotion: 'NEUTRAL',
    hours: 11,
    confidence: 0.63,
  },
]

function build(input: SeedInput): FeedbackDetail {
  const createdAt = hoursAgo(input.hours)
  const updatedAt = hoursAgo(Math.max(0, input.hours - 6))
  const replies = []

  if (input.status === 'REPLIED' || input.status === 'CLOSED') {
    replies.push({
      id: input.id * 100 + 1,
      author: 'ADMIN' as const,
      content:
        input.category === 'FACILITY'
          ? '同学你好，已联系后勤维修组现场核查，相关报修已受理，会尽快处理并在此反馈进展。'
          : '同学你好，你反映的问题已转交相关部门跟进，处理结果会在此同步给你。',
      createdAt: hoursAgo(Math.max(1, input.hours - 20)),
    })
  }

  return {
    id: input.id,
    code: `2026-${String(400 + input.id).padStart(4, '0')}`,
    title: input.title,
    content: input.content,
    category: input.category,
    categoryConfidence: input.confidence,
    emotion: input.emotion,
    emotionScore: input.emotion === 'NEGATIVE' ? 0.82 : input.emotion === 'POSITIVE' ? 0.77 : 0.5,
    status: input.status,
    images: [],
    createdAt,
    updatedAt,
    aiSuggested: true,
    replies,
    similar: [],
    rejectReason: undefined,
  }
}

export const feedbackStore: FeedbackDetail[] = INPUTS.map(build)

// 相似意见：让 1 号与 3 号互相可见，便于演示合并
feedbackStore[0].similar = [
  { id: 3, code: feedbackStore[2].code, title: feedbackStore[2].title, similarity: 0.62 },
]
feedbackStore[2].similar = [
  { id: 1, code: feedbackStore[0].code, title: feedbackStore[0].title, similarity: 0.62 },
]

export const ADMIN_CREDENTIALS = { username: 'admin', password: 'admin123' }

export const DRAFTS = [
  '同学你好，你反映的情况我们已核实。相关部门已安排人员现场处理，预计本周内完成，进展会在这里同步给你。感谢你的反馈。',
  '您好，已收到你的意见并转交对应部门。我们会跟进处理进度，处理完成后第一时间回复你。',
  '同学你好，感谢你的反馈。该问题属于长期存在的设施状况，我们已列入本学期的维修计划，具体排期会在落实后告知。',
]
