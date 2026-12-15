<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { studentApi } from '@/api'
import { ApiError } from '@/api/client'
import type { Feedback, FeedbackReply } from '@/api/types'
import { formatTime, tagName } from '@/api/labels'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, handleStudentForbidden } from '@/utils/errors'
import StampBadge from '@/components/StampBadge.vue'
import InlineNotice from '@/components/InlineNotice.vue'
import EmptyState from '@/components/EmptyState.vue'
import CommentSection from '@/components/CommentSection.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const detail = ref<Feedback | null>(null)
const replies = ref<FeedbackReply[]>([])
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const followUp = ref('')
const sending = ref(false)
const uploadInput = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
const uploadNotice = ref('')
const urging = ref(false)
const urgedLocal = ref(false)

const isSquareDetail = computed(() => route.name === 'student-square-detail')
const uploadPartial = computed(() => route.query.upload === 'partial')
const isOwn = computed(() => {
  if (!detail.value) return false
  if (!isSquareDetail.value) return true
  return (
    auth.studentUserId != null &&
    detail.value.studentId != null &&
    Number(detail.value.studentId) === auth.studentUserId
  )
})
const canInteract = computed(
  () => detail.value?.status === 'PENDING' || detail.value?.status === 'HANDLING' || detail.value?.status === 'REPLIED',
)
const canFollowUp = computed(() => isOwn.value && detail.value?.status === 'REPLIED')
const canUpload = computed(() => isOwn.value && canInteract.value)
const canUrge = computed(
  () => isSquareDetail.value && !isOwn.value && canInteract.value && !urgedLocal.value,
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const id = String(route.params.id)
    const [item, list] = await Promise.all([studentApi.detail(id), studentApi.replies(id)])
    detail.value = item
    replies.value = list
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    if (isSquareDetail.value && e instanceof ApiError && (e.code === 404 || e.code === 403)) {
      void router.replace({ name: 'student-square', query: { missing: '1' } })
      return
    }
    error.value = errorMessage(e, '加载失败')
  } finally {
    loading.value = false
  }
}

function replyAuthor(role: string): string {
  if (role === 'ADMIN') return '管理员'
  return isOwn.value ? '你' : '学生'
}

function onCommentCount(count: number) {
  if (detail.value) detail.value.commentCount = count
}

async function urge() {
  if (!detail.value || !canUrge.value) return
  actionError.value = ''
  urging.value = true
  try {
    const res = await studentApi.urge(detail.value.id)
    detail.value.urgeCount = res.urgeCount
    urgedLocal.value = res.urged
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    actionError.value = errorMessage(e, '代催失败')
    if (e instanceof ApiError && e.message.includes('已代催过')) urgedLocal.value = true
  } finally {
    urging.value = false
  }
}

async function submitFollowUp() {
  if (!detail.value || !followUp.value.trim()) return
  sending.value = true
  error.value = ''
  try {
    await studentApi.reply(detail.value.id, followUp.value.trim())
    followUp.value = ''
    await load()
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    error.value = errorMessage(e, '补充失败')
  } finally {
    sending.value = false
  }
}

function pickImages() {
  uploadInput.value?.click()
}

async function onImagesPicked(event: Event) {
  const input = event.target as HTMLInputElement
  const picked = Array.from(input.files ?? [])
  input.value = ''
  if (!detail.value || picked.length === 0) return
  uploadNotice.value = ''
  const existing = detail.value.images ?? []
  const remaining = Math.max(0, 5 - existing.length)
  if (remaining === 0) {
    uploadNotice.value = '每条意见最多上传 5 张图片'
    return
  }
  const accepted: File[] = []
  let skipped = 0
  for (const file of picked.slice(0, remaining)) {
    if (!file.type.startsWith('image/') || file.size > 5 * 1024 * 1024) {
      skipped += 1
      continue
    }
    accepted.push(file)
  }
  const overflow = Math.max(0, picked.length - remaining)
  if (accepted.length === 0) {
    uploadNotice.value = overflow > 0 ? '每条意见最多上传 5 张图片' : '图片格式不支持或超过 5MB'
    return
  }
  uploading.value = true
  let failed = 0
  for (const file of accepted) {
    try {
      await studentApi.upload(detail.value.id, file)
    } catch (e) {
      if (handleStudentForbidden(e, router)) {
        uploading.value = false
        return
      }
      failed += 1
    }
  }
  try {
    await load()
  } finally {
    uploading.value = false
    const totalSkipped = skipped + overflow
    if (failed > 0 || totalSkipped > 0) {
      uploadNotice.value = `已上传 ${accepted.length - failed} 张；${failed} 张上传失败${totalSkipped > 0 ? `，${totalSkipped} 张因格式/大小/数量限制被忽略` : ''}`
    }
  }
}

onMounted(load)
</script>

<template>
  <div class="enter">
    <RouterLink :to="isSquareDetail ? '/square' : '/mine'" class="back">
      {{ isSquareDetail ? '返回广场' : '我的意见' }}
    </RouterLink>

    <p v-if="loading" class="faint detail__loading">正在加载…</p>
    <InlineNotice v-else-if="error && !detail" tone="error" class="detail__error">
      {{ error }}
    </InlineNotice>
    <EmptyState v-else-if="!detail" title="这条意见找不到了" hint="可能已删除，或者链接不对。" />

    <article v-else>
      <p class="detail__code num">编号 {{ detail.id }}</p>
      <h1 class="title detail__title">{{ detail.title }}</h1>
      <div class="detail__state">
        <StampBadge :status="detail.status" />
        <span class="faint">{{ tagName(detail.tagId) }}</span>
        <span class="faint">{{ formatTime(detail.createdAt) }}</span>
        <span v-if="detail.emotion" class="faint">{{ detail.emotion === 'NEGATIVE' ? '负面' : detail.emotion === 'POSITIVE' ? '正面' : '中性' }}</span>
      </div>

      <InlineNotice v-if="detail.status === 'PUBLICITY'" tone="warn" class="detail__publicity">
        公示中：该意见已被管理员撤销发布，公示至 {{ formatTime(detail.publicityUntil) }}。
        <template v-if="detail.revokeReason">撤销原因：{{ detail.revokeReason }}。</template>
        <template v-if="detail.revokedAt">（{{ formatTime(detail.revokedAt) }}）</template>
        <br />
        公示期内只能只读查看，不能代催、评论或补充信息。
      </InlineNotice>

      <hr class="rule" />

      <p class="detail__content">{{ detail.content }}</p>

      <InlineNotice v-if="uploadPartial" tone="warn">
        意见已提交，但部分图片上传失败（存储未启用或网络异常）{{ canUpload ? '，可在下面重新添加' : '' }}。
      </InlineNotice>
      <InlineNotice v-if="uploadNotice" tone="warn">{{ uploadNotice }}</InlineNotice>
      <InlineNotice v-if="actionError" tone="error">{{ actionError }}</InlineNotice>
      <InlineNotice v-if="error" tone="error">{{ error }}</InlineNotice>

      <section
        v-if="(detail.images && detail.images.length) || canUpload"
        class="detail__images"
        aria-label="意见图片"
      >
        <h2 class="detail__h">图片</h2>
        <div v-if="detail.images && detail.images.length" class="img-grid">
          <a
            v-for="img in detail.images"
            :key="img.id"
            :href="img.url"
            target="_blank"
            rel="noopener noreferrer"
            class="img-grid__item"
          >
            <img :src="img.url" :alt="img.fileName || '意见附图'" loading="lazy" />
          </a>
        </div>
        <template v-if="canUpload">
          <button class="btn btn-sm" type="button" :disabled="uploading" @click="pickImages">
            {{ uploading ? '上传中…' : '补充图片' }}
          </button>
          <input
            ref="uploadInput"
            class="file-input"
            type="file"
            accept="image/*"
            multiple
            aria-label="选择要补充的图片"
            @change="onImagesPicked"
          />
          <p class="faint detail__hint">
            单张不超过 5MB，每条意见最多 5 张（当前 {{ detail.images?.length ?? 0 }} 张）；图片上传失败不影响意见本身。
          </p>
        </template>
      </section>

      <div v-if="isSquareDetail && (detail.urgeCount ?? 0) >= 0" class="detail__interact">
        <span class="faint">
          代催 <b class="num">{{ detail.urgeCount ?? 0 }}</b> · 评论
          <b class="num">{{ detail.commentCount ?? 0 }}</b>
        </span>
        <button
          v-if="!isOwn"
          class="btn btn-sm"
          type="button"
          :disabled="urging || !canUrge"
          @click="urge"
        >
          {{ urgedLocal ? '已代催' : !canInteract ? '当前状态不可代催' : urging ? '代催中…' : '代催' }}
        </button>
      </div>

      <template v-if="replies.length">
        <hr class="rule" />
        <h2 class="detail__h">沟通记录</h2>
        <ol class="thread">
          <li v-for="r in replies" :key="r.id" class="thread__item">
            <p class="thread__who">
              {{ replyAuthor(r.senderRole) }}
              <span class="faint">{{ formatTime(r.createdAt) }}</span>
            </p>
            <p class="thread__body">{{ r.replyContent }}</p>
          </li>
        </ol>
      </template>

      <template v-if="canFollowUp">
        <hr class="rule" />
        <label class="field">
          <span class="field-label">补充说明</span>
          <textarea
            v-model="followUp"
            class="textarea"
            maxlength="1000"
            placeholder="如果情况有变化，或者还想补充，写在这里。"
          />
        </label>
        <button class="btn btn-primary" type="button" :disabled="sending" @click="submitFollowUp">
          {{ sending ? '发送中…' : '发送补充' }}
        </button>
      </template>

      <hr class="rule" />
      <CommentSection
        :feedback-id="detail.id"
        mode="student"
        :status="detail.status"
        @count-change="onCommentCount"
      />
    </article>
  </div>
</template>

<style scoped>
.back {
  font-size: var(--fs-sm);
}

.detail__loading {
  margin-top: var(--sp-6);
}

.detail__error {
  margin-top: var(--sp-6);
}

.detail__code {
  margin-top: var(--sp-5);
  font-size: var(--fs-sm);
  color: var(--ink-faint);
  letter-spacing: 0.06em;
}

.detail__title {
  margin-top: var(--sp-2);
}

.detail__state {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-3);
  margin: var(--sp-3) 0;
}

.detail__publicity {
  margin-top: var(--sp-3);
}

.detail__content {
  padding: var(--sp-4) 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.detail__hint {
  margin-top: var(--sp-1);
}

.file-input {
  display: none;
}

.detail__images {
  padding: var(--sp-3) 0;
}

.detail__interact {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-3) 0;
  border-top: 1px dashed var(--rule);
}

.img-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(120px, 1fr));
  gap: var(--sp-2);
  margin: var(--sp-2) 0 var(--sp-3);
}

.img-grid__item {
  display: block;
  border: 1px solid var(--rule);
  border-radius: var(--radius);
  overflow: hidden;
  background: var(--paper-raised);
}

.img-grid__item img {
  display: block;
  width: 100%;
  aspect-ratio: 4 / 3;
  object-fit: cover;
}

.detail__h {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--ink-soft);
  padding-bottom: var(--sp-2);
}

.thread {
  list-style: none;
  margin: 0;
  padding: 0;
}

.thread__item {
  padding: var(--sp-3) 0;
  border-bottom: 1px solid var(--rule);
}

.thread__item:last-child {
  border-bottom: 0;
}

.thread__who {
  display: flex;
  gap: var(--sp-2);
  align-items: baseline;
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.thread__body {
  margin-top: var(--sp-1);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

@media (min-width: 1024px) {
  .detail__content {
    font-size: 16px;
  }
}

@media (max-width: 480px) {
  .detail__state {
    gap: var(--sp-2);
  }

  .detail__interact {
    flex-wrap: wrap;
  }

  .img-grid {
    grid-template-columns: repeat(auto-fill, minmax(96px, 1fr));
  }

  .thread__who {
    flex-wrap: wrap;
  }
}
</style>
