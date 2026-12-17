<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { studentApi } from '@/api'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/utils/errors'
import { isStudentRedirect, safeRedirect } from '@/utils/redirect'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const LAST_EMAIL_KEY = 'cv.student.lastEmail'

const step = ref<'email' | 'code'>('email')
const email = ref(auth.studentEmail || localStorage.getItem(LAST_EMAIL_KEY) || '')
const code = ref('')
const error = ref('')
const notice = ref('')
const devCode = ref('')
const sending = ref(false)
const verifying = ref(false)
const cooldown = ref(0)
const codeInput = ref<HTMLInputElement | null>(null)
let timer: number | undefined

const banned = computed(() => route.query.banned === '1')
const emailValid = computed(() => validEmail(normalizeEmail(email.value)))

function normalizeEmail(raw: string): string {
  return raw.trim().toLowerCase()
}

function validEmail(value: string): boolean {
  return value.length <= 254 && /^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(value)
}

function startCooldown(seconds: number) {
  cooldown.value = Math.max(1, Math.floor(seconds))
  window.clearInterval(timer)
  timer = window.setInterval(() => {
    cooldown.value -= 1
    if (cooldown.value <= 0) {
      cooldown.value = 0
      window.clearInterval(timer)
    }
  }, 1000)
}

function onCodeInput(event: Event) {
  const input = event.target as HTMLInputElement
  code.value = input.value.replace(/\D/g, '').slice(0, 6)
}

async function sendCode() {
  error.value = ''
  notice.value = ''
  const addr = normalizeEmail(email.value)
  if (!validEmail(addr)) {
    error.value = '请输入有效的邮箱地址，例如 name@school.edu.cn。'
    return
  }
  if (sending.value || (step.value === 'code' && cooldown.value > 0)) return
  sending.value = true
  try {
    const res = await studentApi.sendCode(addr)
    email.value = addr
    step.value = 'code'
    code.value = ''
    devCode.value = res.devCode || ''
    startCooldown(res.cooldownSeconds ?? 60)
    notice.value = '验证码已发送，请查收邮件（含垃圾箱）。'
    await nextTick()
    codeInput.value?.focus()
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) {
      startCooldown(e.retryAfter ?? 60)
    }
    error.value = errorMessage(e, '验证码发送失败，请稍后重试')
  } finally {
    sending.value = false
  }
}

function changeEmail() {
  step.value = 'email'
  code.value = ''
  devCode.value = ''
  error.value = ''
  notice.value = ''
  window.clearInterval(timer)
  cooldown.value = 0
}

async function verify() {
  error.value = ''
  notice.value = ''
  const addr = normalizeEmail(email.value)
  if (!/^\d{6}$/.test(code.value)) {
    error.value = '请输入 6 位数字验证码。'
    return
  }
  if (verifying.value) return
  verifying.value = true
  try {
    const res = await studentApi.verifyCode(addr, code.value)
    auth.loginStudent(res.token, res.refreshToken, addr)
    localStorage.setItem(LAST_EMAIL_KEY, addr)
    const target = safeRedirect(route.query.redirect, '/', isStudentRedirect)
    try {
      await auth.loadIdentity()
    } catch {
      // 绑定状态查询失败不阻断登录；后续操作仍由后端 403 引导
    }
    await router.replace(target)
  } catch (e) {
    error.value = errorMessage(e, '登录失败，请检查验证码后重试。')
    if (e instanceof ApiError && e.code === 429 && e.retryAfter) {
      startCooldown(e.retryAfter)
    }
  } finally {
    verifying.value = false
  }
}

function submit() {
  if (step.value === 'email') void sendCode()
  else void verify()
}

onMounted(() => {
  if (banned.value) {
    auth.logoutStudent(false)
  }
})

onUnmounted(() => window.clearInterval(timer))
</script>

<template>
  <div class="login-page">
    <aside class="login-hero">
      <div class="login-hero__top">
        <span class="brand-mark" aria-hidden="true">意见箱</span>
        <span class="login-hero__kicker">CAMPUSVOICE</span>
      </div>
      <div class="login-hero__main">
        <p class="login-hero__eyebrow">校园意见反馈 · 学生端</p>
        <h1 class="login-hero__title">把校园里的小事，<br />认真对待。</h1>
        <p class="login-hero__desc">
          30 秒写清楚一条意见，留下邮箱就能收到处理回音。匿名提交，不公开你的姓名、学号与手机号。
        </p>
        <ul class="login-hero__points">
          <li><span class="num">01</span>邮箱验证码登录，无需记密码</li>
          <li><span class="num">02</span>邮箱仅用于回复通知与身份核验</li>
          <li><span class="num">03</span>绑定学号/手机号后，展示的也只有脱敏标识</li>
        </ul>
      </div>
      <p class="login-hero__foot">CampusVoice · 校园意见治理平台</p>
    </aside>

    <main class="login-panel">
      <div class="login-card">
        <div class="login-card__top">
          <span class="brand-mark brand-mark--mobile" aria-hidden="true">意见箱</span>
          <RouterLink to="/admin/login" class="login-card__admin">管理员入口 →</RouterLink>
        </div>

        <p class="login-card__eyebrow">学生端 · 匿名登录</p>
        <h2 class="display login-card__title">登录 / 注册</h2>
        <p class="login-card__lede">
          首次使用会自动创建匿名账号。验证码将发送到你的邮箱，10 分钟内有效。
        </p>

        <InlineNotice v-if="banned" tone="error" class="login-card__notice">
          该账号已被封禁，无法登录。如有疑问请联系管理员。
        </InlineNotice>
        <InlineNotice v-if="notice" tone="info" class="login-card__notice">{{ notice }}</InlineNotice>
        <InlineNotice v-if="error" tone="error" class="login-card__notice">{{ error }}</InlineNotice>

        <form class="login-form" novalidate @submit.prevent="submit">
          <template v-if="step === 'email'">
            <div class="login-field">
              <label class="login-label" for="student-email">邮箱地址</label>
              <input
                id="student-email"
                v-model="email"
                class="input login-input"
                type="email"
                name="email"
                inputmode="email"
                autocomplete="email"
                autocapitalize="none"
                spellcheck="false"
                maxlength="254"
                placeholder="name@school.edu.cn"
                :aria-invalid="Boolean(error) && !emailValid"
                autofocus
              />
              <p class="login-hint">用于接收验证码与回复通知，不会公开展示。</p>
            </div>

            <button
              class="btn btn-primary btn-block login-submit"
              type="submit"
              :disabled="sending || cooldown > 0"
            >
              {{
                cooldown > 0
                  ? `请 ${cooldown} 秒后再试`
                  : sending
                    ? '发送中…'
                    : '获取验证码'
              }}
            </button>
          </template>

          <template v-else>
            <div class="login-sent">
              <span class="login-sent__text">
                验证码已发送至 <strong>{{ email }}</strong>
              </span>
              <button class="link-btn" type="button" @click="changeEmail">更换邮箱</button>
            </div>

            <div class="login-field">
              <label class="login-label" for="student-code">6 位验证码</label>
              <input
                id="student-code"
                ref="codeInput"
                :value="code"
                class="input login-input login-input--code"
                type="text"
                name="one-time-code"
                inputmode="numeric"
                pattern="[0-9]*"
                autocomplete="one-time-code"
                maxlength="6"
                placeholder="000000"
                :aria-invalid="Boolean(error)"
                @input="onCodeInput"
              />
              <p v-if="devCode" class="dev-code">
                开发环境验证码：<code>{{ devCode }}</code>
              </p>
            </div>

            <button class="btn btn-primary btn-block login-submit" type="submit" :disabled="verifying">
              {{ verifying ? '验证中…' : '验证并登录' }}
            </button>
            <button
              class="btn btn-block login-resend"
              type="button"
              :disabled="sending || cooldown > 0"
              @click="sendCode"
            >
              {{ cooldown > 0 ? `重新发送（${cooldown} 秒）` : sending ? '发送中…' : '重新发送验证码' }}
            </button>
          </template>
        </form>

        <p class="login-card__terms">
          登录即表示你同意：邮箱仅用于意见回复通知与身份核验，不用于其他用途。
        </p>
      </div>
    </main>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100vh;
  min-height: 100dvh;
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
  background: var(--paper);
}

.login-hero {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: var(--sp-7);
  padding: var(--sp-7) clamp(32px, 5vw, 72px) var(--sp-6);
  background:
    radial-gradient(circle at 85% 12%, color-mix(in srgb, var(--indigo) 40%, transparent), transparent 46%),
    linear-gradient(155deg, var(--indigo-deep), color-mix(in srgb, var(--indigo-deep) 78%, #000));
  color: var(--paper);
}

.login-hero__top {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
}

.brand-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 4px 8px;
  border: 1px solid color-mix(in srgb, var(--paper) 55%, transparent);
  color: var(--paper);
  font-family: var(--font-display);
  font-size: var(--fs-sm);
  letter-spacing: 0.18em;
  transform: rotate(-2deg);
}

.brand-mark--mobile {
  border-color: var(--rule-strong);
  color: var(--ink);
  transform: rotate(-2deg);
}

.login-hero__kicker {
  font-size: var(--fs-xs);
  letter-spacing: 0.24em;
  color: color-mix(in srgb, var(--paper) 62%, transparent);
}

.login-hero__main {
  max-width: 520px;
}

.login-hero__eyebrow {
  font-size: var(--fs-sm);
  letter-spacing: 0.14em;
  color: color-mix(in srgb, var(--paper) 68%, transparent);
}

.login-hero__title {
  margin-top: var(--sp-4);
  font-family: var(--font-display);
  font-size: clamp(32px, 3.6vw, 48px);
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: 0.02em;
}

.login-hero__desc {
  margin-top: var(--sp-5);
  max-width: 30em;
  color: color-mix(in srgb, var(--paper) 78%, transparent);
  font-size: var(--fs-body);
}

.login-hero__points {
  list-style: none;
  margin: var(--sp-7) 0 0;
  padding: 0;
  border-top: 1px solid color-mix(in srgb, var(--paper) 22%, transparent);
}

.login-hero__points li {
  display: flex;
  align-items: baseline;
  gap: var(--sp-4);
  padding: var(--sp-3) 0;
  border-bottom: 1px solid color-mix(in srgb, var(--paper) 16%, transparent);
  font-size: var(--fs-sm);
  color: color-mix(in srgb, var(--paper) 86%, transparent);
}

.login-hero__points .num {
  font-size: var(--fs-xs);
  letter-spacing: 0.08em;
  color: color-mix(in srgb, var(--paper) 55%, transparent);
}

.login-hero__foot {
  font-size: var(--fs-xs);
  letter-spacing: 0.08em;
  color: color-mix(in srgb, var(--paper) 50%, transparent);
}

.login-panel {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-7) clamp(24px, 5vw, 64px);
}

.login-card {
  width: 100%;
  max-width: 400px;
}

.login-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-6);
}

.brand-mark--mobile {
  display: none;
}

.login-card__admin {
  font-size: var(--fs-sm);
  color: var(--ink-soft);
  border-bottom: 0;
}

.login-card__admin:hover {
  color: var(--ink);
}

.login-card__eyebrow {
  font-size: var(--fs-xs);
  letter-spacing: 0.16em;
  color: var(--ink-faint);
}

.login-card__title {
  margin-top: var(--sp-2);
  font-size: clamp(28px, 3vw, 34px);
}

.login-card__lede {
  margin-top: var(--sp-3);
  color: var(--ink-soft);
  font-size: var(--fs-sm);
}

.login-card__notice {
  margin-top: var(--sp-4);
}

.login-form {
  margin-top: var(--sp-6);
}

.login-field {
  margin-bottom: var(--sp-4);
}

.login-label {
  display: block;
  margin-bottom: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.login-input {
  min-height: 48px;
  padding: 12px var(--sp-4);
  font-size: var(--fs-body);
}

.login-input--code {
  font-size: 20px;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.35em;
}

.login-input[aria-invalid='true'] {
  border-color: var(--seal);
}

.login-hint {
  margin-top: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}

.login-sent {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-4);
  padding: var(--sp-3);
  border-left: 2px solid var(--rule-strong);
  background: color-mix(in srgb, var(--ink) 3%, transparent);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.login-sent__text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.login-sent strong {
  color: var(--ink);
  font-weight: 600;
}

.link-btn {
  flex-shrink: 0;
  padding: 0;
  background: none;
  border: 0;
  color: var(--indigo);
  font-size: var(--fs-sm);
  border-bottom: 1px solid color-mix(in srgb, var(--indigo) 35%, transparent);
}

.link-btn:hover {
  border-bottom-color: var(--indigo);
}

.dev-code {
  margin-top: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--amber);
}

.dev-code code {
  padding: 1px 6px;
  border: 1px dashed color-mix(in srgb, var(--amber) 50%, transparent);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  letter-spacing: 0.08em;
}

.login-submit {
  margin-top: var(--sp-2);
}

.login-resend {
  margin-top: var(--sp-3);
  min-height: 44px;
  font-size: var(--fs-sm);
}

.login-card__terms {
  margin-top: var(--sp-5);
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--ink-faint);
}

@media (max-width: 900px) {
  .login-page {
    grid-template-columns: 1fr;
  }

  .login-hero {
    display: none;
  }

  .login-panel {
    align-items: flex-start;
    padding: calc(var(--sp-5) + env(safe-area-inset-top)) var(--sp-4)
      calc(var(--sp-7) + env(safe-area-inset-bottom));
  }

  .brand-mark--mobile {
    display: inline-flex;
  }

  .login-card {
    max-width: 440px;
    margin: 0 auto;
  }
}
</style>
