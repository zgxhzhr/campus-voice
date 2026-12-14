<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { studentApi } from '@/api'
import type { FeedbackCategory } from '@/api/types'
import { CATEGORY_OPTIONS } from '@/api/labels'
import { useAuthStore } from '@/stores/auth'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const router = useRouter()

const title = ref('')
const content = ref('')
const category = ref<FeedbackCategory | ''>('')
const error = ref('')
const pending = ref(false)

const email = ref(auth.studentEmail)
const code = ref('')
const sending = ref(false)
const verifying = ref(false)
const cooldown = ref(0)
const codeSent = ref(false)
let timer: number | undefined

const titleLeft = computed(() => 50 - title.value.length)

const formReady = computed(
  () => title.value.trim().length > 0 && content.value.trim().length > 0 && category.value !== '',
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
    startCooldown(res.cooldownSeconds || 60)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '验证码发送失败'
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
    auth.loginStudent(res.token, email.value)
    code.value = ''
    codeSent.value = false
  } catch (e) {
    error.value = e instanceof Error ? e.message : '验证失败'
  } finally {
    verifying.value = false
  }
}

function changeEmail() {
  auth.logoutStudent()
  codeSent.value = false
  code.value = ''
}

async function submit() {
  error.value = ''
  if (!auth.studentReady) {
    error.value = '先验证邮箱，这样我们才能把回复通知到你。'
    return
  }
  if (!formReady.value) {
    error.value = '标题、内容和分类都要填。'
    return
  }
  pending.value = true
  try {
    await studentApi.submit({
      title: title.value.trim(),
      content: content.value.trim(),
      category: category.value as FeedbackCategory,
    })
    await router.push({ name: 'student-mine', query: { submitted: '1' } })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '提交失败，内容已保留'
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="enter">
    <h1 class="display">意见箱</h1>
    <p class="lede submit__lede">30 秒说清楚，留下邮箱就能收到回音。不会记录你的姓名和学号。</p>

    <form class="submit__form" @submit.prevent="submit">
      <label class="field">
        <span class="field-label">标题</span>
        <input
          v-model="title"
          class="input"
          maxlength="50"
          placeholder="一句话说明是什么事"
        />
        <span v-if="titleLeft < 10" class="counter">还能写 {{ titleLeft }} 字</span>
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
        <span class="field-label">分类</span>
        <div class="chips" role="group" aria-label="选择分类">
          <button
            v-for="o in CATEGORY_OPTIONS"
            :key="o.value"
            type="button"
            class="chip"
            :class="{ 'chip--on': category === o.value }"
            :aria-pressed="category === o.value"
            @click="category = o.value"
          >
            {{ o.label }}
          </button>
        </div>
      </div>

      <div class="field">
        <span class="field-label">截图（可选）</span>
        <button class="btn" type="button" disabled>添加图片</button>
        <p class="faint submit__hint">图片上传待后端对象存储接口就绪后开放。</p>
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
            <button
              class="btn"
              type="button"
              :disabled="sending || cooldown > 0"
              @click="sendCode"
            >
              {{ cooldown > 0 ? `${cooldown} 秒` : sending ? '发送中…' : '获取验证码' }}
            </button>
          </div>
          <div v-if="codeSent" class="verify-row verify-row--code">
            <input v-model="code" class="input" inputmode="numeric" placeholder="6 位验证码" />
            <button class="btn" type="button" :disabled="verifying" @click="verify">
              {{ verifying ? '验证中…' : '验证' }}
            </button>
          </div>
          <p v-if="codeSent" class="faint submit__hint">开发环境验证码：123456</p>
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

.submit__btn {
  margin-top: var(--sp-4);
}

.submit__foot {
  margin-top: var(--sp-2);
  text-align: center;
}
</style>
