import type {
  Emotion,
  FeedbackComment,
  FeedbackReply,
  Feedback,
  FeedbackStatus,
} from '@/api/types'

function hoursAgo(h: number): string {
  return new Date(Date.now() - h * 3600_000).toISOString()
}

function daysFromNow(d: number): string {
  return new Date(Date.now() + d * 24 * 3600_000).toISOString()
}

export const MOCK_STUDENT_ID = 1

interface SeedInput {
  id: number
  studentId: number
  title: string
  content: string
  tagId: number
  status: FeedbackStatus
  emotion: Emotion
  hours: number
  confidence: number
  urgeCount?: number
  commentCount?: number
}

const INPUTS: SeedInput[] = [
  {
    id: 1,
    studentId: 1,
    title: '三号宿舍楼热水器连续四天没有热水',
    content:
      '三号宿舍楼 5 层从周一开始就没有热水，晚上洗澡只能去一楼公共浴室，来回要十分钟。已经和宿管反映过一次，说在等维修，但四天过去了还是没有恢复。希望能给个明确的修复时间。',
    tagId: 2,
    status: 'PENDING',
    emotion: 'NEGATIVE',
    hours: 3,
    confidence: 0.86,
    urgeCount: 3,
    commentCount: 1,
  },
  {
    id: 2,
    studentId: 2,
    title: '建议延长图书馆周末开放时间',
    content:
      '现在图书馆周末只开到下午五点，很多同学周末想在里面自习但被迫离开。如果能把周末延到晚上九点，应该能帮到不少人。',
    tagId: 3,
    status: 'HANDLING',
    emotion: 'NEUTRAL',
    hours: 27,
    confidence: 0.74,
    urgeCount: 5,
    commentCount: 1,
  },
  {
    id: 3,
    studentId: 3,
    title: '食堂二楼饭菜里有异物',
    content:
      '今天中午在食堂二楼买的一份土豆丝里吃出一小段塑料绳，已经拍照。这不是第一次了，希望加强后厨卫生检查，并且给个说法。',
    tagId: 2,
    status: 'PENDING',
    emotion: 'NEGATIVE',
    hours: 5,
    confidence: 0.91,
    urgeCount: 2,
  },
  {
    id: 4,
    studentId: 2,
    title: '教学楼 A 座的灯坏了很久没人修',
    content: '教学楼 A 座 302 教室靠窗的两盏灯不亮，晚上上晚课很影响看书，反映过两次了。',
    tagId: 3,
    status: 'REPLIED',
    emotion: 'NEGATIVE',
    hours: 96,
    confidence: 0.8,
    urgeCount: 8,
    commentCount: 1,
  },
  {
    id: 5,
    studentId: 1,
    title: '希望增加体育课的分组人数',
    content: '羽毛球课一个班四十多个人只有六片场地，一节课真正能打的时间不到十五分钟。',
    tagId: 1,
    status: 'REPLIED',
    emotion: 'NEGATIVE',
    hours: 140,
    confidence: 0.68,
    urgeCount: 2,
  },
  {
    id: 6,
    studentId: 3,
    title: '感谢宿管阿姨帮忙找回遗失的电脑',
    content: '上周在洗衣房落下了笔记本电脑，宿管阿姨帮忙收起来还联系了我，特别感谢。',
    tagId: 5,
    status: 'CLOSED',
    emotion: 'POSITIVE',
    hours: 200,
    confidence: 0.55,
    urgeCount: 1,
    commentCount: 1,
  },
  {
    id: 7,
    studentId: 2,
    title: '有人在走廊长期堆放杂物',
    content: '四号宿舍楼 3 层走廊尽头堆了很多纸箱和旧椅子，影响通行，消防通道也被挡住了。',
    tagId: 4,
    status: 'HANDLING',
    emotion: 'NEGATIVE',
    hours: 48,
    confidence: 0.88,
    urgeCount: 4,
  },
  {
    id: 8,
    studentId: 1,
    title: '网络选修课平台频繁崩溃',
    content: '晚上八点到十点登选修课平台经常报错，作业提交不上，希望能扩容或者错峰。',
    tagId: 1,
    status: 'PENDING',
    emotion: 'NEUTRAL',
    hours: 11,
    confidence: 0.63,
  },
  {
    id: 9,
    studentId: 2,
    title: '关于校园卡充值机吞钱问题的公开说明',
    content: '二食堂门口校园卡充值机最近多次出现吞钱不到账的情况，现场张贴的说明与实际情况有出入，希望学校给出统一处理时限。',
    tagId: 2,
    status: 'PUBLICITY',
    emotion: 'NEGATIVE',
    hours: 30,
    confidence: 0.78,
    urgeCount: 6,
    commentCount: 2,
  },
  {
    id: 10,
    studentId: 3,
    title: '历史驳回样例（旧数据）',
    content: '这是一条旧版本被驳回的意见，仅用于管理端展示历史 REJECTED 数据。',
    tagId: 5,
    status: 'REJECTED',
    emotion: 'NEUTRAL',
    hours: 300,
    confidence: 0.5,
  },
]

export const feedbackStore: Feedback[] = INPUTS.map((input) => ({
  id: input.id,
  studentId: input.studentId,
  title: input.title,
  content: input.content,
  tagId: input.tagId,
  emotion: input.emotion,
  emotionScore: input.emotion === 'NEGATIVE' ? 0.82 : input.emotion === 'POSITIVE' ? 0.77 : 0.5,
  status: input.status,
  aiConfidence: input.confidence,
  urgeCount: input.urgeCount ?? 0,
  commentCount: input.commentCount ?? 0,
  ...(input.status === 'PUBLICITY'
    ? {
        publicityStartAt: hoursAgo(24),
        publicityUntil: daysFromNow(6),
        revokedAt: hoursAgo(24),
        revokeReason: '包含未经核实的人身指责，管理员核实后撤销发布',
      }
    : {}),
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

export interface MockComment extends Omit<FeedbackComment, 'mine'> {
  authorId: number
}

export const commentStore: MockComment[] = [
  {
    id: 9001,
    feedbackId: 1,
    authorRole: 'STUDENT',
    authorId: 2,
    authorLabel: '匿名同学#0002',
    content: '我们楼也是，热水问题已经拖了很久了，支持尽快维修。',
    createdAt: hoursAgo(2),
  },
  {
    id: 9002,
    feedbackId: 2,
    authorRole: 'ADMIN',
    authorId: 1,
    authorLabel: '管理员',
    content: '已收到建议，正在与图书馆沟通延长开放时间。',
    createdAt: hoursAgo(20),
  },
  {
    id: 9003,
    feedbackId: 4,
    authorRole: 'STUDENT',
    authorId: 3,
    authorLabel: '匿名同学#0003',
    content: '我们也反映过同样的问题。',
    createdAt: hoursAgo(90),
  },
  {
    id: 9004,
    feedbackId: 6,
    authorRole: 'ADMIN',
    authorId: 1,
    authorLabel: '管理员',
    content: '已转达，感谢同学的理解。',
    createdAt: hoursAgo(170),
  },
  {
    id: 9005,
    feedbackId: 9,
    authorRole: 'STUDENT',
    authorId: 3,
    authorLabel: '匿名同学#0003',
    content: '我也遇到过吞钱，希望尽快统一处理。',
    createdAt: hoursAgo(26),
  },
  {
    id: 9006,
    feedbackId: 9,
    authorRole: 'ADMIN',
    authorId: 1,
    authorLabel: '管理员',
    content: '已发现该意见存在不实信息，现已进入公示期，请大家以官方通知为准。',
    createdAt: hoursAgo(23),
  },
]

export const ADMIN_CREDENTIALS = { username: 'admin', password: 'Campus@2026' }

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

/** 模拟当前学生已代催的意见 ID */
export const urgedFeedbackIds = new Set<number>()

/** 模拟身份绑定状态（页面刷新后归零，方便反复演示未绑定流程） */
export const mockIdentity = {
  bound: false,
  displayCode: 'CV-AB12CD' as string | null,
  boundAt: null as string | null,
}

/** 模拟已被封禁/占用判重的固定学号与手机号 */
export const MOCK_CONFLICT_STUDENT_NO = 'DUP001'
export const MOCK_CONFLICT_PHONE = '13800000000'

/**
 * mock 数据持久化（仅开发环境）：学生端与管理员端通常在不同标签页/刷新后打开，
 * 而模块内存各自独立、刷新会重置种子数据，导致“学生刚提交的意见管理员端看不到”。
 * 这里把可变业务数据写入 localStorage，并用 storage 事件跨标签页同步；
 * 身份绑定状态 mockIdentity 仍保持会话内内存（刷新后重置，便于反复演示未绑定流程）。
 */
const MOCK_STORAGE_KEY = 'cv.mock.data.v1'

interface MockPersistedData {
  feedbackStore: Feedback[]
  replyStore: FeedbackReply[]
  commentStore: MockComment[]
  urgedFeedbackIds: number[]
}

function applyMockData(data: Partial<MockPersistedData>): void {
  if (Array.isArray(data.feedbackStore)) {
    feedbackStore.splice(0, feedbackStore.length, ...data.feedbackStore)
  }
  if (Array.isArray(data.replyStore)) {
    replyStore.splice(0, replyStore.length, ...data.replyStore)
  }
  if (Array.isArray(data.commentStore)) {
    commentStore.splice(0, commentStore.length, ...data.commentStore)
  }
  if (Array.isArray(data.urgedFeedbackIds)) {
    urgedFeedbackIds.clear()
    data.urgedFeedbackIds.forEach((id) => urgedFeedbackIds.add(id))
  }
}

/** 每次 mock 写操作后调用，把当前业务数据落到 localStorage（跨标签页共享） */
export function persistMockData(): void {
  if (typeof window === 'undefined') return
  try {
    const data: MockPersistedData = {
      feedbackStore,
      replyStore,
      commentStore,
      urgedFeedbackIds: [...urgedFeedbackIds],
    }
    window.localStorage.setItem(MOCK_STORAGE_KEY, JSON.stringify(data))
  } catch {
    /* 隐私模式/存储不可用时退回纯内存 mock */
  }
}

if (typeof window !== 'undefined') {
  // 初始化时优先恢复上次会话的数据（若解析失败则使用种子数据）
  try {
    const raw = window.localStorage.getItem(MOCK_STORAGE_KEY)
    if (raw) applyMockData(JSON.parse(raw) as Partial<MockPersistedData>)
  } catch {
    /* 损坏数据忽略，退回种子 */
  }
  // 其他标签页写入后，本标签页同步到最新数据并通知页面刷新队列/统计
  window.addEventListener('storage', (event) => {
    if (event.key !== MOCK_STORAGE_KEY) return
    try {
      if (event.newValue) applyMockData(JSON.parse(event.newValue) as Partial<MockPersistedData>)
    } catch {
      return
    }
    window.dispatchEvent(new Event('cv:feedback-changed'))
  })
}
