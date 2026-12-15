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
import StampBadge from '@/components/StampBadge.vue'
import FieldRow from '@/components/FieldRow.vue'
import InlineNotice from '@/components/InlineNotice.vue'

const route = useRoute()

const detail = ref<Feedback | null>(null)
const replies = ref<FeedbackReply[]>([])
const similar = ref<SimilarItem[]>([])
const loading = ref(false)
const error = ref('')
const actionError = ref('')
const aiNotice = ref('')
const busy = ref(false)

const replyText = ref('')
const rejectReason = ref('')
const rejectOpen = ref(false)
const selectedSimilar = ref<number[]>([])

const id = computed(() => String(route.params.id || ''))
const status = computed(() => detail.value?.status)

const canAccept = computed(() => status.value === 'PENDING')
const canReply = computed(() => status.value === 'HANDLING')
const canReject = computed(() => status.value === 'PENDING')
const canArchive = computed(() => status.value === 'REPLIED')
const canMerge = computed(() => status.value === 'PENDING' || status.value === 'HANDLING')
const showActions = computed(
  () => canAccept.value || canReply.value || canReject.value || canArchive.value,
)

function notifyQueue() {
  window.dispatchEvent(new CustomEvent('cv:feedback-changed'))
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
    error.value = e instanceof Error ? e.message : '加载失败'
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
    actionError.value = e instanceof Error ? e.message : '操作失败'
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
  void run(() => adminApi.updateStatus(target.id, 'CLOSED', '确认解决'))
}

function reject() {
  const target = detail.value
  if (!target) return
  if (!rejectReason.value.trim()) {
    actionError.value = '下架需要填写原因。'
    return
  }
  const reason = rejectReason.value.trim()
  void run(async () => {
    await adminApi.reject(target.id, reason)
    rejectOpen.value = false
    rejectReason.value = ''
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

function backToPending() {
  const target = detail.value
  if (!target) return
  void run(() => adminApi.updateStatus(target.id, 'PENDING', '退回待处理'))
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
    aiNotice.value = e instanceof Error ? e.message : 'AI 暂时不可用，可以手写回复或换个时间再试。'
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
  rejectOpen.value = false
  aiNotice.value = ''
  actionError.value = ''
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

      <section v-if="detail.images && detail.images.length" aria-label="意见图片" class="dossier__images">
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
      </section>

      <template v-if="similar.length">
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
            :disabled="busy || selectedSimilar.length === 0 || !canMerge"
            @click="mergeSimilar"
          >
            合并选中的 {{ selectedSimilar.length }} 条
          </button>
          <p v-if="!canMerge" class="faint">当前状态不可合并意见。</p>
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

      <template v-if="showActions">
        <hr class="rule-strong" />
        <section aria-label="处理" class="reply">
          <h2 class="dossier__h">
            {{ canReply ? '回复学生' : canArchive ? '已回复' : '处理这条意见' }}
          </h2>

          <InlineNotice v-if="aiNotice" tone="warn">{{ aiNotice }}</InlineNotice>
          <InlineNotice v-if="actionError" tone="error">{{ actionError }}</InlineNotice>

          <template v-if="canAccept">
            <p class="faint reply__hint">先受理，进入处理中后再回复或退回待处理。</p>
            <button class="btn btn-primary" type="button" :disabled="busy" @click="accept">
              受理（进入处理中）
            </button>
          </template>

          <template v-if="canReject">
            <button
              class="btn btn-danger reply__reject-btn"
              type="button"
              :disabled="busy"
              @click="rejectOpen = !rejectOpen"
            >
              下架这条
            </button>
            <div v-if="rejectOpen" class="reject">
              <label class="field">
                <span class="field-label">下架原因（会记入审计日志）</span>
                <input v-model="rejectReason" class="input" />
              </label>
              <button class="btn btn-danger" type="button" :disabled="busy" @click="reject">
                确认下架
              </button>
            </div>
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
            <p class="lede">这条已经回复过了。如果学生补充信息，会重新回到处理中。</p>
            <button class="btn" type="button" :disabled="busy" @click="archive">确认解决并关闭</button>
          </template>
        </section>
      </template>

      <p v-else-if="detail.status === 'CLOSED'" class="dossier__done">
        这条已关闭。如果需要继续沟通，学生可以补充反馈重新开启。
      </p>
      <p v-else-if="detail.status === 'REJECTED'" class="dossier__done">
        这条已下架。内容不合规，学生端不再展示。
      </p>
      <p v-else-if="detail.status === 'MERGED'" class="dossier__done">
        这条已并入其他意见，统一回复在 #{{ detail.mergedFromId }}。
      </p>
    </article>
  </div>
</template>

<style scoped>
.dossier-wrap {
  padding: var(--sp-5) var(--sp-6) var(--sp-8);
  max-width: 760px;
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
}

.reply__field {
  margin-top: var(--sp-3);
}

.reply__hint {
  margin-bottom: var(--sp-2);
}

.reply__reject-btn {
  margin-top: var(--sp-2);
}

.reply__actions {
  display: flex;
  gap: var(--sp-2);
  flex-wrap: wrap;
}

.reject {
  margin-top: var(--sp-4);
  padding-top: var(--sp-3);
  border-top: 1px dashed var(--rule-strong);
}

.dossier__done {
  padding: var(--sp-4) 0;
  color: var(--ink-soft);
}
</style>
