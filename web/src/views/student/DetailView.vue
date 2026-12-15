<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { studentApi } from '@/api'
import type { Feedback, FeedbackReply } from '@/api/types'
import { formatTime, tagName } from '@/api/labels'
import StampBadge from '@/components/StampBadge.vue'
import InlineNotice from '@/components/InlineNotice.vue'
import EmptyState from '@/components/EmptyState.vue'

const route = useRoute()
const detail = ref<Feedback | null>(null)
const replies = ref<FeedbackReply[]>([])
const loading = ref(true)
const error = ref('')
const followUp = ref('')
const sending = ref(false)
const uploadInput = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
const uploadNotice = ref('')

const canFollowUp = computed(() => detail.value?.status === 'REPLIED')
const uploadPartial = computed(() => route.query.upload === 'partial')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const id = String(route.params.id)
    const [item, list] = await Promise.all([studentApi.detail(id), studentApi.replies(id)])
    detail.value = item
    replies.value = list
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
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
    error.value = e instanceof Error ? e.message : '补充失败'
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
  uploading.value = true
  uploadNotice.value = ''
  let failed = 0
  for (const file of picked) {
    if (!file.type.startsWith('image/') || file.size > 5 * 1024 * 1024) {
      failed += 1
      continue
    }
    try {
      await studentApi.upload(detail.value.id, file)
    } catch {
      failed += 1
    }
  }
  try {
    await load()
  } finally {
    uploading.value = false
    uploadNotice.value = failed > 0 ? `${failed} 张图片上传失败（格式/大小不符或存储未启用）` : ''
  }
}

onMounted(load)
</script>

<template>
  <div class="enter">
    <RouterLink to="/mine" class="back">我的意见</RouterLink>

    <p v-if="loading" class="faint detail__loading">正在加载…</p>
    <InlineNotice v-else-if="error" tone="error">{{ error }}</InlineNotice>
    <EmptyState v-else-if="!detail" title="这条意见找不到了" hint="可能已删除，或者链接不对。" />

    <article v-else>
      <p class="detail__code num">编号 {{ detail.id }}</p>
      <h1 class="title detail__title">{{ detail.title }}</h1>
      <div class="detail__state">
        <StampBadge :status="detail.status" />
        <span class="faint">{{ tagName(detail.tagId) }}</span>
        <span class="faint">{{ formatTime(detail.createdAt) }}</span>
      </div>

      <hr class="rule" />

      <p class="detail__content">{{ detail.content }}</p>

      <InlineNotice v-if="uploadPartial" tone="warn">
        意见已提交，但部分图片上传失败（存储未启用或网络异常），可在下面重新添加。
      </InlineNotice>
      <InlineNotice v-if="uploadNotice" tone="warn">{{ uploadNotice }}</InlineNotice>

      <section class="detail__images" aria-label="意见图片">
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
        <p v-else class="faint">还没有图片。</p>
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
        <p class="faint detail__hint">单张不超过 5MB；图片可选，上传失败不影响意见本身。</p>
      </section>

      <template v-if="replies.length">
        <hr class="rule" />
        <h2 class="detail__h">沟通记录</h2>
        <ol class="thread">
          <li v-for="r in replies" :key="r.id" class="thread__item">
            <p class="thread__who">
              {{ r.senderRole === 'ADMIN' ? '管理员' : '你' }}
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
  align-items: center;
  gap: var(--sp-3);
  margin: var(--sp-3) 0;
}

.detail__content {
  padding: var(--sp-4) 0;
  white-space: pre-wrap;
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
}
</style>
