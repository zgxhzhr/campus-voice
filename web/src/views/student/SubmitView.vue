<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { studentApi } from '@/api'
import { ApiError } from '@/api/client'
import { loadTags, tagOptions } from '@/api/labels'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, handleStudentForbidden } from '@/utils/errors'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const title = ref('')
const content = ref('')
const tagId = ref<number | null>(null)
const error = ref('')
const pending = ref(false)
const files = ref<File[]>([])
const fileInput = ref<HTMLInputElement | null>(null)
const uploadNotice = ref('')

const email = ref(auth.studentEmail)
const code = ref('')
const sending = ref(false)
const verifying = ref(false)
const cooldown = ref(0)
const codeSent = ref(false)
const devCode = ref('')
let timer: number | undefined

const titleLeft = computed(() => 100 - title.value.length)
const formReady = computed(() => title.value.trim().length > 0 && content.value.trim().length > 0)
const MAX_IMAGE_SIZE = 5 * 1024 * 1024
const MAX_IMAGES = 5
const MAX_TOTAL_SIZE = 25 * 1024 * 1024
const banned = computed(() => route.query.banned === '1')
const showBindPrompt = computed(
  () => auth.studentReady && Boolean(auth.identity) && !auth.identityBound,
)

function startCooldown(seconds: number) {
  cooldown.value = seconds
  window.clearInterval(timer)
  timer = window.setInterval(() => {
    cooldown.value -= 1
    if (cooldown.value <= 0) window.clearInterval(timer)
  }, 1000)
}

onUnmounted(() => window.clearInterval(timer))
onMounted(() => {
  void loadTags()
  if (auth.studentReady && !auth.identity) {
    void auth.loadIdentity().catch(() => {})
  }
})

async function sendCode() {
  error.value = ''
  if (!email.value) {
    error.value = '先填邮箱，验证码会发到这里。'
    return
  }
  sending.value = true
  try {
    const res = await studentApi.sendCode(email.value)
    codeSent.value = true
    devCode.value = res.devCode || ''
    startCooldown(res.cooldownSeconds ?? 60)
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) {
      startCooldown(e.retryAfter ?? 60)
    }
    error.value = errorMessage(e, '验证码发送失败')
  } finally {
    sending.value = false
  }
}

async function verify() {
  error.value = ''
  if (!code.value) {
    error.value = '填入收到的验证码。'
    return
  }
  verifying.value = true
  try {
    const res = await studentApi.verifyCode(email.value, code.value)
    auth.loginStudent(res.token, res.refreshToken, email.value)
    try {
      await auth.loadIdentity()
    } catch {
      // 绑定状态查询失败不阻断登录后的页面，后续操作仍由后端校验
    }
    code.value = ''
    codeSent.value = false
  } catch (e) {
    error.value = errorMessage(e, '验证失败')
  } finally {
    verifying.value = false
  }
}

function changeEmail() {
  auth.logoutStudent()
  codeSent.value = false
  code.value = ''
  devCode.value = ''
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

    <InlineNotice v-if="banned" tone="error" class="submit__notice">
      账号已被封禁，请联系管理员。
    </InlineNotice>
    <InlineNotice v-else-if="showBindPrompt" tone="warn" class="submit__notice">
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
        <span class="field-label">邮箱（只用于接收回复）</span>
        <div v-if="auth.studentReady" class="verified">
          <span>{{ auth.studentEmail }}</span>
          <button class="btn btn-sm" type="button" @click="changeEmail">换一个</button>
        </div>
        <template v-else>
          <div class="verify-row">
            <input v-model="email" type="email" class="input" placeholder="you@example.edu" />
            <button class="btn" type="button" :disabled="sending || cooldown > 0" @click="sendCode">
              {{ cooldown > 0 ? `${cooldown} 秒` : sending ? '发送中…' : '获取验证码' }}
            </button>
          </div>
          <div v-if="codeSent" class="verify-row verify-row--code">
            <input v-model="code" class="input" inputmode="numeric" placeholder="6 位验证码" />
            <button class="btn" type="button" :disabled="verifying" @click="verify">
              {{ verifying ? '验证中…' : '验证' }}
            </button>
          </div>
          <p v-if="devCode" class="faint submit__hint">开发环境验证码：{{ devCode }}</p>
        </template>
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

.verify-row {
  display: flex;
  gap: var(--sp-2);
}

.verify-row .input {
  flex: 1;
  min-width: 0;
}

.verify-row--code {
  margin-top: var(--sp-2);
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
