<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { adminApi } from '@/api'
import type { Emotion, Feedback, FeedbackReply, SimilarItem } from '@/api/types'
import {
  EMOTION_OPTIONS,
  emotionName,
  formatTime,
  loadTags,
  tagOptions,
  tagName,
} from '@/api/labels'
import { errorMessage } from '@/utils/errors'
import StampBadge from '@/components/StampBadge.vue'
import FieldRow from '@/components/FieldRow.vue'
import InlineNotice from '@/components/InlineNotice.vue'
import CommentSection from '@/components/CommentSection.vue'

const route = useRoute()

const detail = ref<Feedback | null>(null)
const replies = ref<FeedbackReply[]>([])
const similar = ref<SimilarItem[]>([])
const loading = ref(false)
const error = ref('')
const actionError = ref('')
const aiNotice = ref('')
const unbanNotice = ref('')
const unbanError = ref('')
const busy = ref(false)

const replyText = ref('')
const revokeReason = ref('')
const revokeOpen = ref(false)
const selectedSimilar = ref<number[]>([])

const id = computed(() => String(route.params.id || ''))
const status = computed(() => detail.value?.status)

const canAccept = computed(() => status.value === 'PENDING')
const canReply = computed(() => status.value === 'HANDLING')
const canArchive = computed(() => status.value === 'REPLIED' || status.value === 'PUBLICITY')
const canReopen = computed(() => status.value === 'REPLIED')
const canReopenPending = computed(
  () => status.value === 'CLOSED' || status.value === 'REJECTED' || status.value === 'PUBLICITY',
)
const canRevoke = computed(() =>
  ['PENDING', 'HANDLING', 'REPLIED', 'CLOSED'].includes(status.value ?? ''),
)
const canMerge = computed(() => status.value === 'PENDING' || status.value === 'HANDLING')
const showActions = computed(
  () =>
    canAccept.value ||
    canReply.value ||
    canArchive.value ||
    canReopen.value ||
    canReopenPending.value ||
    canRevoke.value,
)
const actionTitle = computed(() => {
  if (canReply.value) return '回复学生'
  if (status.value === 'PUBLICITY') return '公示期操作'
  if (status.value === 'CLOSED') return '已关闭'
  if (status.value === 'REJECTED') return '历史无效意见'
  if (canArchive.value) return '已回复'
  return '处理这条意见'
})

function notifyQueue() {
  window.dispatchEvent(new CustomEvent('cv:feedback-changed'))
}

function onCommentCount(count: number) {
  if (detail.value) detail.value.commentCount = count
}

async function load() {
  loading.value = true
  error.value = ''
  selectedSimilar.value = []
  try {
    const key = id.value
    const [item, replyList, similarList] = await Promise.all([
      adminApi.detail(key),
      adminApi.replies(key),
      adminApi.similar(key),
    ])
    detail.value = item
    replies.value = replyList
    similar.value = similarList
  } catch (e) {
    error.value = errorMessage(e, '加载失败')
    detail.value = null
  } finally {
    loading.value = false
  }
}

async function run(fn: () => Promise<unknown>) {
  actionError.value = ''
  busy.value = true
  try {
    await fn()
    await load()
    notifyQueue()
  } catch (e) {
    actionError.value = errorMessage(e, '操作失败')
  } finally {
    busy.value = false
  }
}

function changeTag(value: string) {
  const target = detail.value
  if (!target) return
  void run(() => adminApi.updateTag(target.id, Number(value)))
}

function changeEmotion(value: string) {
  const target = detail.value
  if (!target) return
  void run(() => adminApi.updateEmotion(target.id, value as Emotion))
}

function accept() {
  const target = detail.value
  if (!target) return
  void run(() => adminApi.updateStatus(target.id, 'HANDLING', '管理员受理'))
}

function archive() {
  const target = detail.value
  if (!target) return
  void run(() =>
    adminApi.updateStatus(target.id, 'CLOSED', target.status === 'PUBLICITY' ? '公示归档' : '确认解决'),
  )
}

function backToPending() {
  const target = detail.value
  if (!target) return
  void run(() => adminApi.updateStatus(target.id, 'PENDING', '退回待处理'))
}

function reopenHandling() {
  const target = detail.value
  if (!target) return
  void run(() => adminApi.updateStatus(target.id, 'HANDLING', '重新处理'))
}

function reopenPending() {
  const target = detail.value
  if (!target) return
  const reason = target.status === 'CLOSED' ? '重新打开' : '恢复待处理'
  void run(() => adminApi.updateStatus(target.id, 'PENDING', reason))
}

function submitRevoke() {
  const target = detail.value
  if (!target) return
  if (revokeReason.value.trim().length > 200) {
    actionError.value = '撤销原因不超过 200 字'
    return
  }
  const reason = revokeReason.value.trim()
  void run(async () => {
    await adminApi.revoke(target.id, reason || undefined)
    revokeOpen.value = false
    revokeReason.value = ''
  })
}

function mergeSimilar() {
  const target = detail.value
  if (!target) return
  if (!canMerge.value) {
    actionError.value = '当前状态不可合并意见。'
    return
  }
  if (selectedSimilar.value.length === 0) {
    actionError.value = '先勾选要合并的意见。'
    return
  }
  const ids = [...selectedSimilar.value]
  const ok = window.confirm(`确认将选中的 ${ids.length} 条意见合并到 #${target.id}？合并后不可撤销。`)
  if (!ok) return
  void run(() => adminApi.merge(target.id, ids))
}

async function unbanStudent() {
  const target = detail.value
  if (!target || target.studentId == null) return
  const ok = window.confirm(`确认解除学生 #${target.studentId} 的封禁？解除后该学生可重新登录。`)
  if (!ok) return
  unbanNotice.value = ''
  unbanError.value = ''
  busy.value = true
  try {
    await adminApi.unbanStudent(target.studentId)
    unbanNotice.value = '已解除封禁，学生可重新登录'
  } catch (e) {
    unbanError.value = errorMessage(e, '解除封禁失败')
  } finally {
    busy.value = false
  }
}

async function generateDraft() {
  const target = detail.value
  if (!target) return
  aiNotice.value = ''
  busy.value = true
  try {
    const res = await adminApi.aiDraft(target.id)
    replyText.value = res.draft
  } catch (e) {
    aiNotice.value = errorMessage(e, 'AI 暂时不可用，可以手写回复或换个时间再试。')
  } finally {
    busy.value = false
  }
}

function sendReply() {
  const target = detail.value
  if (!target) return
  if (!replyText.value.trim()) {
    actionError.value = '回复内容不能为空。'
    return
  }
  const content = replyText.value.trim()
  void run(async () => {
    await adminApi.reply(target.id, content)
    replyText.value = ''
  })
}

watch(id, () => {
  replyText.value = ''
  revokeOpen.value = false
  revokeReason.value = ''
  aiNotice.value = ''
  actionError.value = ''
  unbanNotice.value = ''
  unbanError.value = ''
  selectedSimilar.value = []
  void load()
})

onMounted(() => {
  void loadTags()
  void load()
})
</script>

<template>
  <div class="dossier-wrap">
    <RouterLink to="/admin" class="dossier__back">← 返回队列</RouterLink>
    <p v-if="loading" class="dossier__hint">正在打开卷宗…</p>
    <InlineNotice v-else-if="error" tone="error">{{ error }}</InlineNotice>

    <article v-else-if="detail" class="dossier enter">
      <header class="dossier__head">
        <p class="dossier__code num">编号 {{ detail.id }}</p>
        <h1 class="title dossier__title">{{ detail.title }}</h1>
        <div class="dossier__state">
          <StampBadge :status="detail.status" />
          <span class="faint">提交于 {{ formatTime(detail.createdAt) }}</span>
        </div>
      </header>

      <hr class="rule-strong" />

      <section class="dossier__content" aria-label="意见正文">
        <p>{{ detail.content }}</p>
      </section>

      <section
        v-if="detail.images && detail.images.length"
        aria-label="意见图片"
        class="dossier__images"
      >
        <h2 class="dossier__h">图片</h2>
        <div class="img-grid">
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
      </section>

      <section v-if="detail.status === 'PUBLICITY'" class="publicity" aria-label="公示期信息">
        <h2 class="dossier__h">公示期</h2>
        <p><strong>公示中</strong> · 公示至 {{ formatTime(detail.publicityUntil) }}</p>
        <p v-if="detail.revokeReason">撤销原因：{{ detail.revokeReason }}</p>
        <p v-if="detail.revokedAt" class="faint">撤销时间：{{ formatTime(detail.revokedAt) }}</p>
        <p class="faint">公示期内广场只读展示，不可代催、评论或补充信息。</p>
      </section>

      <hr class="rule" />

      <section aria-label="AI 判断">
        <h2 class="dossier__h">AI 判断</h2>
        <FieldRow label="分类">
          <div class="dossier__edit">
            <span>{{ tagName(detail.tagId) }}</span>
            <span v-if="detail.aiConfidence != null" class="faint num">
              置信度 {{ detail.aiConfidence.toFixed(2) }}
            </span>
            <select
              class="mini-select"
              :value="detail.tagId ?? ''"
              :disabled="busy"
              aria-label="修改分类"
              @change="changeTag(($event.target as HTMLSelectElement).value)"
            >
              <option v-if="detail.tagId == null" value="">未分类</option>
              <option v-for="o in tagOptions" :key="o.id" :value="o.id">{{ o.name }}</option>
            </select>
          </div>
        </FieldRow>
        <FieldRow label="情绪">
          <div class="dossier__edit">
            <span>{{ emotionName(detail.emotion) }}</span>
            <span v-if="detail.emotionScore != null" class="faint num">
              强度 {{ detail.emotionScore.toFixed(2) }}
            </span>
            <select
              class="mini-select"
              :value="detail.emotion ?? 'NEUTRAL'"
              :disabled="busy"
              aria-label="修改情绪"
              @change="changeEmotion(($event.target as HTMLSelectElement).value)"
            >
              <option v-for="o in EMOTION_OPTIONS" :key="o.value" :value="o.value">
                {{ o.label }}
              </option>
            </select>
          </div>
        </FieldRow>
        <FieldRow label="标记">
          <span class="faint">{{ detail.aiFlagged || '无敏感标记' }}</span>
        </FieldRow>
        <FieldRow label="互动">
          <span class="faint">
            代催 <b class="num">{{ detail.urgeCount ?? 0 }}</b> · 评论
            <b class="num">{{ detail.commentCount ?? 0 }}</b>
          </span>
        </FieldRow>
      </section>

      <template v-if="similar.length && canMerge">
        <hr class="rule" />
        <section aria-label="相似意见">
          <h2 class="dossier__h">相似意见</h2>
          <ul class="similar">
            <li v-for="s in similar" :key="s.feedbackId" class="similar__item">
              <label class="similar__label">
                <input v-model="selectedSimilar" type="checkbox" :value="s.feedbackId" />
                <span class="faint num">#{{ s.feedbackId }}</span>
                <span class="similar__title">{{ s.title }}</span>
                <span class="num faint">{{ Math.round(s.similarity * 100) }}% 相似</span>
              </label>
            </li>
          </ul>
          <button
            class="btn"
            type="button"
            :disabled="busy || selectedSimilar.length === 0"
            @click="mergeSimilar"
          >
            合并选中的 {{ selectedSimilar.length }} 条
          </button>
        </section>
      </template>

      <template v-if="replies.length">
        <hr class="rule" />
        <section aria-label="沟通记录">
          <h2 class="dossier__h">沟通记录</h2>
          <ol class="thread">
            <li v-for="r in replies" :key="r.id" class="thread__item">
              <p class="thread__who">
                {{ r.senderRole === 'ADMIN' ? '管理员' : '学生' }}
                <span class="faint">{{ formatTime(r.createdAt) }}</span>
              </p>
              <p class="thread__body">{{ r.replyContent }}</p>
            </li>
          </ol>
        </section>
      </template>

      <hr class="rule" />
      <CommentSection
        :feedback-id="detail.id"
        mode="admin"
        @count-change="onCommentCount"
      />

      <hr class="rule" />
      <section v-if="detail.studentId != null" class="dossier__student" aria-label="学生账号">
        <h2 class="dossier__h">学生账号</h2>
        <InlineNotice v-if="unbanNotice" tone="info">{{ unbanNotice }}</InlineNotice>
        <InlineNotice v-if="unbanError" tone="error">{{ unbanError }}</InlineNotice>
        <p class="faint">学生 ID {{ detail.studentId }}（内部标识）</p>
        <button class="btn" type="button" :disabled="busy" @click="unbanStudent">
          解除该学生封禁（如已封禁）
        </button>
      </section>

      <template v-if="showActions">
        <hr class="rule-strong" />
        <section aria-label="处理" class="reply">
          <h2 class="dossier__h">{{ actionTitle }}</h2>

          <InlineNotice v-if="aiNotice" tone="warn">{{ aiNotice }}</InlineNotice>
          <InlineNotice v-if="actionError" tone="error">{{ actionError }}</InlineNotice>

          <template v-if="canAccept">
            <p class="faint reply__hint">先受理，进入处理中后再回复或退回待处理。</p>
            <button class="btn btn-primary" type="button" :disabled="busy" @click="accept">
              受理（进入处理中）
            </button>
          </template>

          <template v-if="canReply">
            <button class="btn" type="button" :disabled="busy" @click="generateDraft">
              {{ busy ? '处理中…' : 'AI 生成草稿' }}
            </button>
            <label class="field reply__field">
              <span class="field-label">回复内容（发出前请确认措辞）</span>
              <textarea
                v-model="replyText"
                class="textarea"
                maxlength="1000"
                placeholder="草稿会填在这里，可以直接改。"
                aria-label="回复内容"
              />
            </label>
            <div class="reply__actions">
              <button class="btn btn-primary" type="button" :disabled="busy" @click="sendReply">
                发送回复
              </button>
              <button class="btn" type="button" :disabled="busy" @click="backToPending">
                退回待处理
              </button>
            </div>
          </template>

          <template v-if="canArchive">
            <p v-if="detail.status === 'REPLIED'" class="lede">
              这条已经回复过了。如果学生补充信息，会重新回到处理中。
            </p>
            <div v-if="detail.status === 'REPLIED'" class="reply__actions reply__hint">
              <button class="btn" type="button" :disabled="busy" @click="archive">
                确认解决并关闭
              </button>
              <button class="btn" type="button" :disabled="busy" @click="reopenHandling">
                重新处理（回到处理中）
              </button>
            </div>
            <button
              v-if="detail.status === 'PUBLICITY'"
              class="btn"
              type="button"
              :disabled="busy"
              @click="archive"
            >
              归档（关闭）
            </button>
          </template>

          <template v-if="canReopenPending">
            <button
              v-if="detail.status === 'PUBLICITY'"
              class="btn reply__spaced"
              type="button"
              :disabled="busy"
              @click="reopenPending"
            >
              恢复待处理
            </button>
            <button
              v-if="detail.status === 'CLOSED'"
              class="btn btn-primary"
              type="button"
              :disabled="busy"
              @click="reopenPending"
            >
              重新打开（回到待处理）
            </button>
            <button
              v-if="detail.status === 'REJECTED'"
              class="btn btn-primary"
              type="button"
              :disabled="busy"
              @click="reopenPending"
            >
              恢复待处理
            </button>
          </template>

          <template v-if="canRevoke">
            <button
              class="btn btn-danger reply__revoke-btn"
              type="button"
              :disabled="busy"
              @click="revokeOpen = !revokeOpen"
            >
              撤销发布
            </button>
            <div v-if="revokeOpen" class="revoke">
              <p class="faint reply__hint">
                撤销后该意见进入公示期（默认 7 天），公示期内广场只读展示；同一学生累计多次被撤销发布（默认 3 次）将自动封禁其账号并强制下线。
              </p>
              <label class="field">
                <span class="field-label">撤销原因（选填，≤200 字）</span>
                <textarea
                  v-model="revokeReason"
                  class="textarea"
                  maxlength="200"
                  placeholder="说明撤销发布的原因（记入审计）"
                />
                <span class="counter num">{{ revokeReason.length }} / 200</span>
              </label>
              <button class="btn btn-danger" type="button" :disabled="busy" @click="submitRevoke">
                确认撤销发布
              </button>
            </div>
          </template>
        </section>
      </template>

      <p v-else-if="detail.status === 'MERGED'" class="dossier__done">
        这条已并入其他意见，统一回复在 #{{ detail.mergedFromId }}。
      </p>
    </article>
  </div>
</template>

<style scoped>
.dossier-wrap {
  padding: var(--sp-5) var(--sp-6) var(--sp-8);
  max-width: 860px;
  width: 100%;
  margin: 0 auto;
}

.dossier__back {
  display: none;
  margin-bottom: var(--sp-3);
  font-size: var(--fs-sm);
}

.dossier__hint {
  padding: var(--sp-5) 0;
  color: var(--ink-faint);
}

.dossier__head {
  padding-bottom: var(--sp-4);
}

.dossier__code {
  font-family: var(--font-display);
  font-size: var(--fs-sm);
  color: var(--ink-faint);
  letter-spacing: 0.08em;
}

.dossier__title {
  margin-top: var(--sp-2);
}

.dossier__state {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-3);
  margin-top: var(--sp-3);
}

.dossier__content {
  padding: var(--sp-4) 0;
}

.dossier__content p {
  white-space: pre-wrap;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.publicity {
  margin: var(--sp-3) 0;
  padding: var(--sp-3) var(--sp-4);
  border-left: 3px solid var(--plum);
  background: var(--paper-raised);
}

.publicity p {
  margin-bottom: var(--sp-1);
}

.dossier__images {
  padding: var(--sp-3) 0;
}

.img-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(120px, 1fr));
  gap: var(--sp-2);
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

.dossier__h {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--ink-soft);
  letter-spacing: 0.04em;
  margin-bottom: var(--sp-2);
}

section {
  padding: var(--sp-4) 0;
}

.dossier__edit {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
}

.mini-select {
  margin-left: auto;
  max-width: 120px;
  padding: 4px 6px;
  font-size: var(--fs-sm);
  background: var(--paper-raised);
  border: 1px solid var(--rule);
  border-radius: var(--radius);
}

.similar {
  list-style: none;
  padding: 0;
  margin: 0 0 var(--sp-3);
}

.similar__item {
  display: flex;
  align-items: baseline;
  gap: var(--sp-3);
  padding: var(--sp-2) 0;
  border-bottom: 1px solid var(--rule);
}

.similar__label {
  display: flex;
  align-items: baseline;
  gap: var(--sp-3);
  flex: 1;
  cursor: pointer;
}

.similar__title {
  flex: 1;
}

.thread {
  list-style: none;
  padding: 0;
  margin: 0;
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

.reply__field {
  margin-top: var(--sp-3);
}

.reply__hint {
  margin-bottom: var(--sp-2);
}

.reply__spaced {
  margin-left: var(--sp-2);
}

.reply__revoke-btn {
  margin-top: var(--sp-3);
}

.reply__actions {
  display: flex;
  gap: var(--sp-2);
  flex-wrap: wrap;
}

.dossier__student .btn {
  margin-top: var(--sp-2);
}

.revoke {
  margin-top: var(--sp-4);
  padding-top: var(--sp-3);
  border-top: 1px dashed var(--rule-strong);
}

.dossier__done {
  padding: var(--sp-4) 0;
  color: var(--ink-soft);
}

@media (min-width: 1440px) {
  .dossier-wrap {
    padding-left: var(--sp-7);
    padding-right: var(--sp-7);
  }
}

@media (max-width: 767px) {
  .dossier-wrap {
    padding: var(--sp-4) var(--sp-4) calc(var(--sp-8) + env(safe-area-inset-bottom));
  }

  .dossier__back {
    display: inline-block;
  }

  .dossier__edit {
    flex-wrap: wrap;
  }

  .mini-select {
    margin-left: 0;
  }

  .similar__label {
    flex-wrap: wrap;
    gap: var(--sp-2);
  }

  .thread__who {
    flex-wrap: wrap;
  }

  .reply__actions .btn {
    flex: 1 1 140px;
  }

  .publicity {
    padding: var(--sp-3);
  }
}

@media (max-width: 480px) {
  .img-grid {
    grid-template-columns: repeat(auto-fill, minmax(96px, 1fr));
  }
}
</style>
