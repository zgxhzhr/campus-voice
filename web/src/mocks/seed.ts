import type { Emotion, Feedback, FeedbackReply, FeedbackStatus } from '@/api/types'

function hoursAgo(h: number): string {
  return new Date(Date.now() - h * 3600_000).toISOString()
}

interface SeedInput {
  id: number
  title: string
  content: string
  tagId: number
  status: FeedbackStatus
  emotion: Emotion
  hours: number
  confidence: number
}

const INPUTS: SeedInput[] = [
  {
    id: 1,
    title: '三号宿舍楼热水器连续四天没有热水',
    content:
      '三号宿舍楼 5 层从周一开始就没有热水，晚上洗澡只能去一楼公共浴室，来回要十分钟。已经和宿管反映过一次，说在等维修，但四天过去了还是没有恢复。希望能给个明确的修复时间。',
    tagId: 2,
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
    tagId: 3,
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
    tagId: 2,
    status: 'PENDING',
    emotion: 'NEGATIVE',
    hours: 5,
    confidence: 0.91,
  },
  {
    id: 4,
    title: '教学楼 A 座的灯坏了很久没人修',
    content: '教学楼 A 座 302 教室靠窗的两盏灯不亮，晚上上晚课很影响看书，反映过两次了。',
    tagId: 3,
    status: 'REPLIED',
    emotion: 'NEGATIVE',
    hours: 96,
    confidence: 0.8,
  },
  {
    id: 5,
    title: '希望增加体育课的分组人数',
    content: '羽毛球课一个班四十多个人只有六片场地，一节课真正能打的时间不到十五分钟。',
    tagId: 1,
    status: 'REPLIED',
    emotion: 'NEGATIVE',
    hours: 140,
    confidence: 0.68,
  },
  {
    id: 6,
    title: '感谢宿管阿姨帮忙找回遗失的电脑',
    content: '上周在洗衣房落下了笔记本电脑，宿管阿姨帮忙收起来还联系了我，特别感谢。',
    tagId: 5,
    status: 'CLOSED',
    emotion: 'POSITIVE',
    hours: 200,
    confidence: 0.55,
  },
  {
    id: 7,
    title: '有人在走廊长期堆放杂物',
    content: '四号宿舍楼 3 层走廊尽头堆了很多纸箱和旧椅子，影响通行，消防通道也被挡住了。',
    tagId: 4,
    status: 'HANDLING',
    emotion: 'NEGATIVE',
    hours: 48,
    confidence: 0.88,
  },
  {
    id: 8,
    title: '网络选修课平台频繁崩溃',
    content: '晚上八点到十点登选修课平台经常报错，作业提交不上，希望能扩容或者错峰。',
    tagId: 1,
    status: 'PENDING',
    emotion: 'NEUTRAL',
    hours: 11,
    confidence: 0.63,
  },
]

export const feedbackStore: Feedback[] = INPUTS.map((input) => ({
  id: input.id,
  studentId: 1,
  title: input.title,
  content: input.content,
  tagId: input.tagId,
  emotion: input.emotion,
  emotionScore: input.emotion === 'NEGATIVE' ? 0.82 : input.emotion === 'POSITIVE' ? 0.77 : 0.5,
  status: input.status,
  aiConfidence: input.confidence,
  createdAt: hoursAgo(input.hours),
  updatedAt: hoursAgo(Math.max(0, input.hours - 6)),
  images: [],
}))

export const replyStore: FeedbackReply[] = [
  {
    id: 401,
    feedbackId: 4,
    senderRole: 'ADMIN',
    replyContent: '同学你好，已联系后勤维修组现场核查，相关报修已受理，会尽快处理并在此反馈进展。',
    replyType: 'MANUAL',
    createdAt: hoursAgo(80),
  },
  {
    id: 501,
    feedbackId: 5,
    senderRole: 'ADMIN',
    replyContent: '同学你好，你反映的情况已转交教务处，正在协调下学期场地安排。',
    replyType: 'MANUAL',
    createdAt: hoursAgo(120),
  },
  {
    id: 601,
    feedbackId: 6,
    senderRole: 'ADMIN',
    replyContent: '收到你的感谢，已转达宿舍管理科。',
    replyType: 'MANUAL',
    createdAt: hoursAgo(180),
  },
]

export const ADMIN_CREDENTIALS = { username: 'admin', password: 'admin123' }

export const TAG_SEED = [
  { id: 1, name: '教学', color: '#3B82F6' },
  { id: 2, name: '后勤', color: '#EFAA17' },
  { id: 3, name: '设施', color: '#27D2BF' },
  { id: 4, name: '安全', color: '#E8463A' },
  { id: 5, name: '其他', color: '#85FABF' },
]

export const DRAFTS = [
  '同学你好，你反映的情况我们已核实。相关部门已安排人员现场处理，预计本周内完成，进展会在这里同步给你。感谢你的反馈。',
  '您好，已收到你的意见并转交对应部门。我们会跟进处理进度，处理完成后第一时间回复你。',
  '同学你好，感谢你的反馈。该问题属于长期存在的设施状况，我们已列入本学期的维修计划，具体排期会在落实后告知。',
]
