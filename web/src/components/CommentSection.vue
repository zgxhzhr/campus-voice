<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { adminApi, studentApi } from '@/api'
import type { FeedbackComment, FeedbackStatus } from '@/api/types'
import { formatTime } from '@/api/labels'
import { errorMessage, handleStudentForbidden } from '@/utils/errors'
import InlineNotice from './InlineNotice.vue'

const props = defineProps<{
  feedbackId: number | string
  mode: 'student' | 'admin'
  status?: FeedbackStatus | null
  size?: number
}>()

const emit = defineEmits<{
  (e: 'count-change', count: number): void
}>()

const router = useRouter()
const size = props.size ?? 10
const comments = ref<FeedbackComment[]>([])
const total = ref(0)
const pages = ref(0)
const page = ref(1)
const loading = ref(false)
const error = ref('')
const content = ref('')
const submitting = ref(false)

const canPost = computed(() => {
  if (props.mode === 'admin') return true
  if (!props.status) return true
  return ['PENDING', 'HANDLING', 'REPLIED'].includes(props.status)
})

const readonlyHint = computed(() => {
  if (props.status === 'PUBLICITY') return '公示期内评论仅可查看，不能发表。'
  if (props.status === 'CLOSED') return '该意见已关闭，评论仅可查看。'
  return '当前状态仅可查看评论。'
})

async function load(targetPage = page.value) {
  loading.value = true
  error.value = ''
  try {
    const res =
      props.mode === 'student'
        ? await studentApi.comments(props.feedbackId, targetPage, size)
        : await adminApi.comments(props.feedbackId, targetPage, size)
    comments.value = res.records
    total.value = res.total
    pages.value = res.pages
    page.value = res.page || targetPage
    emit('count-change', total.value)
  } catch (e) {
    if (props.mode === 'student' && handleStudentForbidden(e, router)) return
    error.value = errorMessage(e, '评论加载失败')
  } finally {
    loading.value = false
  }
}

async function submitComment() {
  error.value = ''
  const text = content.value.trim()
  if (!text) {
    error.value = '评论内容不能为空'
    return
  }
  if (text.length > 500) {
    error.value = '评论内容不超过 500 字'
    return
  }
  submitting.value = true
  try {
    if (props.mode === 'student') {
      await studentApi.addComment(props.feedbackId, text)
    } else {
      await adminApi.addComment(props.feedbackId, text)
    }
    content.value = ''
    const nextTotal = total.value + 1
    const target = Math.max(1, Math.ceil(nextTotal / size))
    await load(target)
  } catch (e) {
    if (props.mode === 'student' && handleStudentForbidden(e, router)) return
    error.value = errorMessage(e, '发表评论失败')
  } finally {
    submitting.value = false
  }
}

async function removeComment(comment: FeedbackComment) {
  if (!window.confirm('确认删除这条评论？删除后不可恢复。')) return
  error.value = ''
  try {
    if (props.mode === 'student') {
      await studentApi.deleteComment(props.feedbackId, comment.id)
    } else {
      await adminApi.deleteComment(props.feedbackId, comment.id)
    }
    const target = comments.value.length === 1 && page.value > 1 ? page.value - 1 : page.value
    await load(target)
  } catch (e) {
    if (props.mode === 'student' && handleStudentForbidden(e, router)) return
    error.value = errorMessage(e, '删除评论失败')
  }
}

watch(
  () => props.feedbackId,
  () => {
    page.value = 1
    void load(1)
  },
)

onMounted(() => void load(1))
</script>

<template>
  <section class="comments" aria-label="评论">
    <div class="comments__head">
      <h2 class="comments__title">评论</h2>
      <span class="faint num">{{ total }}</span>
    </div>

    <InlineNotice v-if="error" tone="error">{{ error }}</InlineNotice>
    <p v-if="loading && comments.length === 0" class="faint comments__hint">正在加载评论…</p>
    <p v-else-if="!loading && comments.length === 0" class="faint comments__hint">还没有评论。</p>

    <ul v-if="comments.length > 0" class="comment-list">
      <li v-for="c in comments" :key="c.id" class="comment">
        <div class="comment__meta">
          <span class="comment__author" :class="{ 'comment__author--admin': c.authorRole === 'ADMIN' }">
            {{ c.authorLabel }}
          </span>
          <span class="faint">{{ formatTime(c.createdAt) }}</span>
          <button
            v-if="mode === 'admin' || (mode === 'student' && c.mine)"
            class="comment__del"
            type="button"
            @click="removeComment(c)"
          >
            删除
          </button>
        </div>
        <p class="comment__body">{{ c.content }}</p>
      </li>
    </ul>

    <div v-if="pages > 1" class="comments__pager">
      <button class="btn btn-sm" type="button" :disabled="loading || page <= 1" @click="load(page - 1)">
        上一页
      </button>
      <span class="faint num">{{ page }} / {{ pages }}</span>
      <button
        class="btn btn-sm"
        type="button"
        :disabled="loading || page >= pages"
        @click="load(page + 1)"
      >
        下一页
      </button>
    </div>

    <template v-if="canPost">
      <label class="field comments__field">
        <span class="field-label">{{ mode === 'admin' ? '管理员评论' : '发表评论' }}</span>
        <textarea
          v-model="content"
          class="textarea"
          maxlength="500"
          :placeholder="mode === 'admin' ? '以管理员身份发表评论（会记入审计）' : '补充信息或发表看法…'"
        />
        <span class="counter num">{{ content.length }} / 500</span>
      </label>
      <button class="btn btn-primary comments__submit" type="button" :disabled="submitting" @click="submitComment">
        {{ submitting ? '发送中…' : '发表评论' }}
      </button>
    </template>
    <p v-else class="faint comments__readonly">{{ readonlyHint }}</p>
  </section>
</template>

<style scoped>
.comments {
  padding: var(--sp-4) 0;
}

.comments__head {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  margin-bottom: var(--sp-2);
}

.comments__title {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--ink-soft);
  letter-spacing: 0.04em;
}

.comments__hint {
  padding: var(--sp-2) 0;
  font-size: var(--fs-sm);
}

.comment-list {
  list-style: none;
  padding: 0;
  margin: 0;
}

.comment {
  padding: var(--sp-3) 0;
  border-bottom: 1px solid var(--rule);
}

.comment:last-child {
  border-bottom: 0;
}

.comment__meta {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.comment__author {
  font-weight: 600;
  color: var(--ink-soft);
}

.comment__author--admin {
  color: var(--indigo);
}

.comment__del {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--seal);
  background: none;
  border: 0;
  padding: 0;
}

.comment__body {
  margin-top: var(--sp-1);
  white-space: pre-wrap;
}

.comments__pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--sp-3);
  padding: var(--sp-3) 0;
}

.comments__field {
  margin-top: var(--sp-3);
}

.comments__readonly {
  margin-top: var(--sp-3);
  font-size: var(--fs-sm);
}

.comment__body {
  overflow-wrap: anywhere;
}

@media (max-width: 480px) {
  .comment__meta {
    flex-wrap: wrap;
    row-gap: var(--sp-1);
  }

  .comments__pager {
    flex-wrap: wrap;
    gap: var(--sp-2);
  }

  .comments__submit {
    width: 100%;
  }
}
</style>
