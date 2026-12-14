<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { adminApi } from '@/api'
import type { Emotion, FeedbackCategory, FeedbackDetail } from '@/api/types'
import {
  CATEGORY_LABEL,
  CATEGORY_OPTIONS,
  EMOTION_LABEL,
  EMOTION_OPTIONS,
  formatTime,
} from '@/api/labels'
import StampBadge from '@/components/StampBadge.vue'
import FieldRow from '@/components/FieldRow.vue'
import InlineNotice from '@/components/InlineNotice.vue'

const route = useRoute()

const detail = ref<FeedbackDetail | null>(null)
const loading = ref(false)
const error = ref('')
const actionError = ref('')
const aiNotice = ref('')
const busy = ref(false)

const replyText = ref('')
const rejectReason = ref('')
const rejectOpen = ref(false)

const id = computed(() => String(route.params.id || ''))
const status = computed(() => detail.value?.status)

const canAccept = computed(() => status.value === 'PENDING')
const canReply = computed(() => status.value === 'PENDING' || status.value === 'HANDLING')
const canReject = computed(() => status.value === 'PENDING' || status.value === 'HANDLING')
const canArchive = computed(() => status.value === 'REPLIED')

function notifyQueue() {
  window.dispatchEvent(new CustomEvent('cv:feedback-changed'))
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    detail.value = await adminApi.detail(id.value)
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

function changeCategory(value: string) {
  if (!detail.value) return
  void run(() => adminApi.updateTag(detail.value!.id, value as FeedbackCategory))
}

function changeEmotion(value: string) {
  if (!detail.value) return
  void run(() => adminApi.updateEmotion(detail.value!.id, value as Emotion))
}

function accept() {
  if (!detail.value) return
  void run(() => adminApi.updateStatus(detail.value!.id, 'HANDLING', '管理员受理'))
}

function archive() {
  if (!detail.value) return
  void run(() => adminApi.updateStatus(detail.value!.id, 'CLOSED', '确认解决'))
}

function reject() {
  if (!detail.value) return
  if (!rejectReason.value.trim()) {
    actionError.value = '下架需要填写原因。'
    return
  }
  const reason = rejectReason.value.trim()
  void run(async () => {
    await adminApi.reject(detail.value!.id, reason)
    rejectOpen.value = false
    rejectReason.value = ''
  })
}

function mergeSimilar() {
  if (!detail.value || detail.value.similar.length === 0) return
  const target = detail.value
  void run(() => adminApi.merge(target.id, target.similar.map((s) => s.id)))
}

async function generateDraft() {
  if (!detail.value) return
  aiNotice.value = ''
  busy.value = true
  try {
    const res = await adminApi.aiDraft(detail.value.id)
    replyText.value = res.draft
  } catch (e) {
    aiNotice.value = e instanceof Error ? e.message : 'AI 暂时不可用，可以手写回复或换个时间再试。'
  } finally {
    busy.value = false
  }
}

function sendReply() {
  if (!detail.value) return
  if (!replyText.value.trim()) {
    actionError.value = '回复内容不能为空。'
    return
  }
  const content = replyText.value.trim()
  void run(async () => {
    await adminApi.reply(detail.value!.id, content)
    replyText.value = ''
  })
}

watch(id, () => {
  replyText.value = ''
  rejectOpen.value = false
  aiNotice.value = ''
  actionError.value = ''
  void load()
})

onMounted(load)
</script>

<template>
  <div class="dossier-wrap">
    <p v-if="loading" class="dossier__hint">正在打开卷宗…</p>
    <InlineNotice v-else-if="error" tone="error">{{ error }}</InlineNotice>

    <article v-else-if="detail" class="dossier enter">
      <header class="dossier__head">
        <p class="dossier__code num">{{ detail.code }}</p>
        <h1 class="title dossier__title">{{ detail.title }}</h1>
        <div class="dossier__state">
          <StampBadge :status="detail.status" />
          <span class="faint">提交于 {{ formatTime(detail.createdAt) }}</span>
        </div>
      </header>

      <hr class="rule-strong" />

      <section class="dossier__content" aria-label="意见正文">
        <p>{{ detail.content }}</p>
        <figure v-if="detail.images.length" class="dossier__images">
          <img v-for="src in detail.images" :key="src" :src="src" alt="学生上传的截图" />
        </figure>
      </section>

      <hr class="rule" />

      <section aria-label="AI 判断">
        <h2 class="dossier__h">AI 判断</h2>
        <FieldRow label="分类">
          <div class="dossier__edit">
            <span>{{ CATEGORY_LABEL[detail.category] }}</span>
            <span v-if="detail.categoryConfidence != null" class="faint num">
              置信度 {{ detail.categoryConfidence.toFixed(2) }}
            </span>
            <select
              class="mini-select"
              :value="detail.category"
              :disabled="busy"
              aria-label="修改分类"
              @change="changeCategory(($event.target as HTMLSelectElement).value)"
            >
              <option v-for="o in CATEGORY_OPTIONS" :key="o.value" :value="o.value">
                {{ o.label }}
              </option>
            </select>
          </div>
        </FieldRow>
        <FieldRow label="情绪">
          <div class="dossier__edit">
            <span>{{ detail.emotion ? EMOTION_LABEL[detail.emotion] : '未判定' }}</span>
            <span v-if="detail.emotionScore != null" class="faint num">
              强度 {{ detail.emotionScore.toFixed(2) }}
            </span>
            <select
              class="mini-select"
              :value="detail.emotion || 'NEUTRAL'"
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
        <FieldRow label="来源">
          <span class="faint">{{ detail.aiSuggested ? 'AI 初判，尚未人工确认' : '已人工确认' }}</span>
        </FieldRow>
      </section>

      <template v-if="detail.similar.length">
        <hr class="rule" />
        <section aria-label="相似意见">
          <h2 class="dossier__h">相似意见</h2>
          <ul class="similar">
            <li v-for="s in detail.similar" :key="s.id" class="similar__item">
              <span class="faint num">{{ s.code }}</span>
              <span class="similar__title">{{ s.title }}</span>
              <span class="num faint">{{ Math.round(s.similarity * 100) }}% 相似</span>
            </li>
          </ul>
          <button class="btn" type="button" :disabled="busy" @click="mergeSimilar">
            合并这些意见
          </button>
        </section>
      </template>

      <template v-if="detail.replies.length">
        <hr class="rule" />
        <section aria-label="沟通记录">
          <h2 class="dossier__h">沟通记录</h2>
          <ol class="thread">
            <li v-for="r in detail.replies" :key="r.id" class="thread__item">
              <p class="thread__who">
                {{ r.author === 'ADMIN' ? '管理员' : '学生' }}
                <span class="faint">{{ formatTime(r.createdAt) }}</span>
              </p>
              <p class="thread__body">{{ r.content }}</p>
            </li>
          </ol>
        </section>
      </template>

      <template v-if="canReply || canArchive">
        <hr class="rule-strong" />
        <section aria-label="回复" class="reply">
          <h2 class="dossier__h">{{ canReply ? '回复学生' : '已回复' }}</h2>

          <InlineNotice v-if="aiNotice" tone="warn">{{ aiNotice }}</InlineNotice>
          <InlineNotice v-if="actionError" tone="error">{{ actionError }}</InlineNotice>

          <template v-if="canReply">
            <button class="btn" type="button" :disabled="busy" @click="generateDraft">
              {{ busy ? '处理中…' : 'AI 生成草稿' }}
            </button>
            <label class="field reply__field">
              <span class="field-label">回复内容（发出前请确认措辞）</span>
              <textarea
                v-model="replyText"
                class="textarea"
                placeholder="草稿会填在这里，可以直接改。"
                aria-label="回复内容"
              />
            </label>
            <div class="reply__actions">
              <button class="btn btn-primary" type="button" :disabled="busy" @click="sendReply">
                发送回复
              </button>
              <button v-if="canAccept" class="btn" type="button" :disabled="busy" @click="accept">
                先受理
              </button>
              <button
                v-if="canReject"
                class="btn btn-danger"
                type="button"
                :disabled="busy"
                @click="rejectOpen = !rejectOpen"
              >
                下架这条
              </button>
            </div>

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

          <template v-else>
            <p class="lede">这条已经回复过了。如果学生补充信息，会重新回到处理中。</p>
            <button class="btn" type="button" :disabled="busy" @click="archive">确认解决并归档</button>
          </template>
        </section>
      </template>

      <p v-else-if="detail.status === 'CLOSED'" class="dossier__done">
        这条已归档。如果需要继续沟通，学生可以补充反馈重新开启。
      </p>
      <p v-else-if="detail.status === 'REJECTED'" class="dossier__done">
        这条已下架。原因：{{ detail.rejectReason || '未记录' }}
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
  display: flex;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
}

.dossier__images img {
  width: 140px;
  height: 140px;
  object-fit: cover;
  border: 1px solid var(--rule);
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
