<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { studentApi } from '@/api'
import { loadTags, tagOptions } from '@/api/labels'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, handleStudentForbidden } from '@/utils/errors'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const router = useRouter()

const title = ref('')
const content = ref('')
const tagId = ref<number | null>(null)
const error = ref('')
const pending = ref(false)
const files = ref<File[]>([])
const fileInput = ref<HTMLInputElement | null>(null)
const uploadNotice = ref('')

const titleLeft = computed(() => 100 - title.value.length)
const formReady = computed(() => title.value.trim().length > 0 && content.value.trim().length > 0)
const MAX_IMAGE_SIZE = 5 * 1024 * 1024
const MAX_IMAGES = 5
const MAX_TOTAL_SIZE = 25 * 1024 * 1024
const showBindPrompt = computed(
  () => auth.studentReady && Boolean(auth.identity) && !auth.identityBound,
)

onMounted(() => {
  void loadTags()
  if (auth.studentReady && !auth.identity) {
    void auth.loadIdentity().catch(() => {})
  }
})

async function switchAccount() {
  await auth.logoutStudent()
  await router.push({ name: 'student-login', query: { redirect: '/' } })
}

function pickFiles() {
  fileInput.value?.click()
}

function onFilesPicked(event: Event) {
  const input = event.target as HTMLInputElement
  const picked = Array.from(input.files ?? [])
  input.value = ''
  if (picked.length === 0) return
  uploadNotice.value = ''
  const accepted: File[] = []
  const rejected: string[] = []
  const remainingSlots = Math.max(0, MAX_IMAGES - files.value.length)
  let existingBytes = files.value.reduce((sum, f) => sum + f.size, 0)
  for (const file of picked) {
    if (!file.type.startsWith('image/')) {
      rejected.push(`${file.name}（不是图片）`)
    } else if (file.size > MAX_IMAGE_SIZE) {
      rejected.push(`${file.name}（超过 5MB）`)
    } else if (accepted.length >= remainingSlots) {
      rejected.push(`${file.name}（超过 ${MAX_IMAGES} 张上限）`)
    } else if (existingBytes + file.size > MAX_TOTAL_SIZE) {
      rejected.push(`${file.name}（累计超过 25MB）`)
    } else {
      accepted.push(file)
      existingBytes += file.size
    }
  }
  files.value = [...files.value, ...accepted]
  if (rejected.length > 0) {
    uploadNotice.value = `已忽略：${rejected.join('、')}`
  }
}

function removeFile(index: number) {
  files.value = files.value.filter((_, i) => i !== index)
}

async function submit() {
  error.value = ''
  if (!auth.studentReady) {
    error.value = '先验证邮箱，这样我们才能把回复通知到你。'
    return
  }
  if (!formReady.value) {
    error.value = '标题和内容都要填。'
    return
  }
  pending.value = true
  try {
    const created = await studentApi.submit({
      title: title.value.trim(),
      content: content.value.trim(),
      tagId: tagId.value,
    })
    let failed = 0
    for (const file of files.value) {
      try {
        await studentApi.upload(created.id, file)
      } catch {
        failed += 1
      }
    }
    await router.push({
      name: 'student-detail',
      params: { id: created.id },
      query: failed > 0 ? { upload: 'partial' } : {},
    })
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    error.value = errorMessage(e, '提交失败，内容已保留')
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="enter submit-view">
    <h1 class="display">意见箱</h1>
    <p class="lede submit__lede">30 秒说清楚，留下邮箱就能收到回音。不会记录你的姓名和学号。</p>

    <InlineNotice v-if="showBindPrompt" tone="warn" class="submit__notice">
      提交前需完成身份绑定（学号/姓名/手机）。
      <RouterLink :to="{ name: 'student-bind', query: { redirect: '/' } }">去绑定</RouterLink>
    </InlineNotice>

    <form class="submit__form" @submit.prevent="submit">
      <label class="field">
        <span class="field-label">标题</span>
        <input v-model="title" class="input" maxlength="100" placeholder="一句话说明是什么事" />
        <span v-if="titleLeft < 20" class="counter">还能写 {{ titleLeft }} 字</span>
      </label>

      <label class="field">
        <span class="field-label">具体内容</span>
        <textarea
          v-model="content"
          class="textarea"
          maxlength="1000"
          placeholder="时间、地点、现在的影响。写得具体一点，处理起来更快。"
        />
        <span class="counter num">{{ content.length }} / 1000</span>
      </label>

      <div class="field">
        <span class="field-label">分类（可选，不选由 AI 自动判断）</span>
        <div class="chips" role="group" aria-label="选择分类">
          <button
            v-for="o in tagOptions"
            :key="o.id"
            type="button"
            class="chip"
            :class="{ 'chip--on': tagId === o.id }"
            :aria-pressed="tagId === o.id"
            @click="tagId = tagId === o.id ? null : o.id"
          >
            {{ o.name }}
          </button>
        </div>
        <p class="faint submit__hint">再次点击可取消选择；管理员会在处理前确认 AI 分类。</p>
      </div>

      <div class="field">
        <span class="field-label">截图（可选）</span>
        <button
          class="btn"
          type="button"
          :disabled="pending || files.length >= MAX_IMAGES"
          @click="pickFiles"
        >
          添加图片
        </button>
        <input
          ref="fileInput"
          class="file-input"
          type="file"
          accept="image/*"
          multiple
          aria-label="选择要上传的图片"
          @change="onFilesPicked"
        />
        <div v-if="files.length > 0" class="picked">
          <div v-for="(file, index) in files" :key="`${file.name}-${index}`" class="picked__row">
            <span class="picked__name">{{ file.name }}</span>
            <span class="faint num">{{ Math.max(1, Math.round(file.size / 1024)) }} KB</span>
            <button class="btn btn-sm" type="button" :disabled="pending" @click="removeFile(index)">
              移除
            </button>
          </div>
        </div>
        <p v-if="uploadNotice" class="faint submit__hint">{{ uploadNotice }}</p>
        <p class="faint submit__hint">
          单张不超过 5MB，最多 5 张、累计不超过 25MB。文字提交成功后逐张上传；图片上传失败不影响文字意见，可在详情页补传。
        </p>
      </div>

      <hr class="rule" />

      <div class="field">
        <span class="field-label">当前登录邮箱</span>
        <div class="verified">
          <span>{{ auth.studentEmail || '未绑定邮箱（可在「账号」页绑定）' }}</span>
          <button class="btn btn-sm" type="button" :disabled="pending" @click="switchAccount">
            切换账号
          </button>
        </div>
        <p class="faint submit__hint">
          回复通知会发送到邮箱，邮箱可在
          <RouterLink to="/account">账号</RouterLink>
          页换绑；未绑定邮箱时请先绑定。
        </p>
      </div>

      <InlineNotice v-if="error" tone="error">{{ error }}</InlineNotice>

      <button class="btn btn-primary btn-block submit__btn" type="submit" :disabled="pending">
        {{ pending ? '正在提交…' : '提交意见' }}
      </button>
      <p class="faint submit__foot">提交后可以在「我的意见」里用同一邮箱查看进度。</p>
    </form>
  </div>
</template>

<style scoped>
.submit__lede {
  margin-top: var(--sp-2);
}

.submit__notice {
  margin-top: var(--sp-3);
}

.submit__form {
  margin-top: var(--sp-6);
}

.submit__form .rule {
  margin: var(--sp-5) 0;
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
}

.chip {
  min-height: 40px;
  padding: 0 var(--sp-4);
  border: 1px solid var(--rule-strong);
  border-radius: 999px;
  background: transparent;
  color: var(--ink-soft);
  font-size: var(--fs-sm);
  transition: all var(--dur) ease-out;
}

.chip:hover {
  border-color: var(--ink);
  color: var(--ink);
}

.chip--on {
  background: var(--ink);
  border-color: var(--ink);
  color: var(--paper-raised);
}

.verified {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  background: var(--paper-raised);
  border: 1px solid var(--rule);
  border-radius: var(--radius);
}

.verified span {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}

.btn-sm {
  min-height: 32px;
  padding: 0 var(--sp-3);
  font-size: var(--fs-sm);
}

.submit__hint {
  margin-top: var(--sp-1);
}

.file-input {
  display: none;
}

.picked {
  margin-top: var(--sp-2);
  border-top: 1px solid var(--rule);
}

.picked__row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) 0;
  border-bottom: 1px solid var(--rule);
  font-size: var(--fs-sm);
}

.picked__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.submit__btn {
  margin-top: var(--sp-4);
}

.submit__foot {
  margin-top: var(--sp-2);
  text-align: center;
}

@media (min-width: 1024px) {
  .submit-view {
    max-width: 560px;
    margin-left: auto;
    margin-right: auto;
  }
}

@media (max-width: 480px) {
  .verify-row {
    flex-wrap: wrap;
  }

  .verify-row .input {
    flex: 1 1 160px;
  }

  .verify-row .btn {
    flex-shrink: 0;
  }

  .picked__row {
    flex-wrap: wrap;
  }
}
</style>
