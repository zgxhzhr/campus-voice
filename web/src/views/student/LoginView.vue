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

const LAST_IDENTIFIER_KEY = 'cv.student.lastIdentifier'
const LEGACY_EMAIL_KEY = 'cv.student.lastEmail'

type LoginMode = 'code' | 'password'

const mode = ref<LoginMode>('code')
const step = ref<'identifier' | 'code'>('identifier')
const identifier = ref(
  auth.studentEmail || localStorage.getItem(LAST_IDENTIFIER_KEY) || localStorage.getItem(LEGACY_EMAIL_KEY) || '',
)
const code = ref('')
const password = ref('')
const showPassword = ref(false)
const error = ref('')
const notice = ref('')
const devCode = ref('')
const sending = ref(false)
const verifying = ref(false)
const entering = ref(false)
const cooldown = ref(0)
const sentTo = ref('')
const loginRetry = ref(0)
const codeInput = ref<HTMLInputElement | null>(null)
let cooldownTimer: number | undefined
let retryTimer: number | undefined

const banned = computed(() => route.query.banned === '1')
const registerTarget = computed(() => ({
  name: 'student-register',
  query: typeof route.query.redirect === 'string' ? { redirect: route.query.redirect } : {},
}))
const phoneLike = computed(() => isPhoneLike(identifier.value))
const identifierValid = computed(() => validIdentifier(identifier.value))
const channelLabel = computed(() => (isPhoneLike(sentTo.value || identifier.value) ? '短信' : '邮件'))
const cooldownForCurrent = computed(
  () => cooldown.value > 0 && sentTo.value === normalizeIdentifier(identifier.value),
)
const loginLocked = computed(() => loginRetry.value > 0)

function isPhoneLike(raw: string): boolean {
  return /^[+]?[0-9\s\-()]{5,20}$/.test(raw.trim())
}

function normalizeIdentifier(raw: string): string {
  const trimmed = raw.trim()
  if (isPhoneLike(trimmed)) {
    let s = trimmed.replace(/[\s\-()]/g, '')
    if (s.startsWith('+86')) s = s.slice(3)
    else if (s.startsWith('86') && s.length === 13) s = s.slice(2)
    return s
  }
  return trimmed.toLowerCase()
}

function validIdentifier(raw: string): boolean {
  const trimmed = raw.trim()
  if (!trimmed) return false
  if (isPhoneLike(trimmed)) {
    return /^1[3-9]\d{9}$/.test(normalizeIdentifier(trimmed))
  }
  const email = normalizeIdentifier(trimmed)
  return email.length <= 254 && /^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(email)
}

function identifierError(): string {
  return phoneLike.value
    ? '请输入 11 位中国大陆手机号，例如 13800138000。'
    : '请输入有效的邮箱地址，例如 name@school.edu.cn。'
}

function startCooldown(seconds: number, target: string) {
  sentTo.value = target
  cooldown.value = Math.max(1, Math.floor(seconds))
  window.clearInterval(cooldownTimer)
  cooldownTimer = window.setInterval(() => {
    cooldown.value -= 1
    if (cooldown.value <= 0) {
      cooldown.value = 0
      window.clearInterval(cooldownTimer)
    }
  }, 1000)
}

function startLoginRetry(seconds: number) {
  loginRetry.value = Math.max(1, Math.floor(seconds))
  window.clearInterval(retryTimer)
  retryTimer = window.setInterval(() => {
    loginRetry.value -= 1
    if (loginRetry.value <= 0) {
      loginRetry.value = 0
      window.clearInterval(retryTimer)
    }
  }, 1000)
}

function onCodeInput(event: Event) {
  const input = event.target as HTMLInputElement
  code.value = input.value.replace(/\D/g, '').slice(0, 6)
}

function clearError() {
  if (error.value) error.value = ''
}

function switchMode(next: LoginMode) {
  if (mode.value === next) return
  mode.value = next
  error.value = ''
  notice.value = ''
  code.value = ''
  devCode.value = ''
  step.value = 'identifier'
  password.value = ''
}

async function sendCode() {
  error.value = ''
  notice.value = ''
  if (sending.value || cooldownForCurrent.value) return
  if (!identifierValid.value) {
    error.value = identifierError()
    return
  }
  const target = normalizeIdentifier(identifier.value)
  sending.value = true
  try {
    const res = await studentApi.sendLoginCode(target)
    identifier.value = target
    step.value = 'code'
    code.value = ''
    devCode.value = res.devCode || ''
    startCooldown(res.cooldownSeconds ?? 60, target)
    notice.value =
      res.channel === 'sms' ? '验证码已发送，请查收短信。' : '验证码已发送，请查收邮件（含垃圾箱）。'
    await nextTick()
    codeInput.value?.focus()
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) {
      startCooldown(e.retryAfter ?? 60, target)
    }
    error.value = errorMessage(e, '验证码发送失败，请稍后重试')
  } finally {
    sending.value = false
  }
}

function changeIdentifier() {
  step.value = 'identifier'
  code.value = ''
  devCode.value = ''
  error.value = ''
  notice.value = ''
  window.clearInterval(cooldownTimer)
  cooldown.value = 0
  sentTo.value = ''
}

async function finishLogin(token: string, refreshToken: string, usedIdentifier: string) {
  const normalized = normalizeIdentifier(usedIdentifier)
  const isPhone = isPhoneLike(usedIdentifier)
  auth.loginStudent(token, refreshToken, isPhone ? '' : normalized)
  localStorage.setItem(LAST_IDENTIFIER_KEY, normalized)
  if (!isPhone) localStorage.setItem(LEGACY_EMAIL_KEY, normalized)
  else localStorage.removeItem(LEGACY_EMAIL_KEY)
  try {
    await auth.loadIdentity()
  } catch {
    // 绑定状态查询失败不阻断登录；后续操作仍由后端 403 引导
  }
  const target = safeRedirect(route.query.redirect, '/', isStudentRedirect)
  await router.replace(target)
}

async function codeLogin() {
  error.value = ''
  notice.value = ''
  if (!/^\d{6}$/.test(code.value)) {
    error.value = '请输入 6 位数字验证码。'
    return
  }
  if (verifying.value || loginLocked.value) return
  const target = sentTo.value || normalizeIdentifier(identifier.value)
  verifying.value = true
  try {
    const res = await studentApi.loginByCode(target, code.value)
    await finishLogin(res.token, res.refreshToken, target)
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) startLoginRetry(e.retryAfter ?? 60)
    error.value = errorMessage(e, '登录失败，请检查验证码后重试。')
  } finally {
    verifying.value = false
  }
}

async function passwordLogin() {
  error.value = ''
  notice.value = ''
  if (!identifierValid.value) {
    error.value = identifierError()
    return
  }
  if (!password.value) {
    error.value = '请输入登录密码。'
    return
  }
  if (new TextEncoder().encode(password.value).length > 72) {
    error.value = '密码长度超出限制。'
    return
  }
  if (entering.value || loginLocked.value) return
  entering.value = true
  try {
    const target = normalizeIdentifier(identifier.value)
    const res = await studentApi.loginByPassword(target, password.value)
    await finishLogin(res.token, res.refreshToken, target)
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) startLoginRetry(e.retryAfter ?? 60)
    error.value = errorMessage(e, '登录失败，请检查账号和密码。')
  } finally {
    entering.value = false
  }
}

function submit() {
  if (mode.value === 'code') {
    if (step.value === 'identifier') void sendCode()
    else void codeLogin()
  } else {
    void passwordLogin()
  }
}

onMounted(() => {
  if (banned.value) {
    auth.logoutStudent(false)
  }
})

onUnmounted(() => {
  window.clearInterval(cooldownTimer)
  window.clearInterval(retryTimer)
})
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
          30 秒写清楚一条意见，留下联系方式就能收到处理回音。匿名提交，不公开你的姓名、学号与手机号。
        </p>
        <ul class="login-hero__points">
          <li><span class="num">01</span>手机号或邮箱都能登录，验证码 / 密码任选</li>
          <li><span class="num">02</span>首次验证码登录自动注册匿名账号</li>
          <li><span class="num">03</span>登录后可换绑邮箱、设置登录密码</li>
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
          支持手机号或邮箱登录，可用验证码或密码。验证码 10 分钟内有效，未注册账号验证通过后自动创建。
        </p>

        <InlineNotice v-if="banned" tone="error" class="login-card__notice">
          该账号已被封禁，无法登录。如有疑问请联系管理员。
        </InlineNotice>
        <InlineNotice v-if="notice" tone="info" class="login-card__notice">{{ notice }}</InlineNotice>
        <InlineNotice v-if="error" tone="error" class="login-card__notice">{{ error }}</InlineNotice>

        <div class="auth-tabs" role="tablist" aria-label="登录方式">
          <button
            type="button"
            role="tab"
            class="auth-tab"
            :class="{ 'auth-tab--on': mode === 'code' }"
            :aria-selected="mode === 'code'"
            @click="switchMode('code')"
          >
            验证码登录
          </button>
          <button
            type="button"
            role="tab"
            class="auth-tab"
            :class="{ 'auth-tab--on': mode === 'password' }"
            :aria-selected="mode === 'password'"
            @click="switchMode('password')"
          >
            密码登录
          </button>
        </div>

        <form class="login-form" novalidate @submit.prevent="submit">
          <template v-if="mode === 'code'">
            <template v-if="step === 'identifier'">
              <div class="login-field">
                <label class="login-label" for="student-identifier">手机号或邮箱</label>
                <input
                  id="student-identifier"
                  v-model="identifier"
                  class="input login-input"
                  type="text"
                  name="username"
                  inputmode="email"
                  autocomplete="username"
                  autocapitalize="none"
                  spellcheck="false"
                  maxlength="254"
                  placeholder="手机号 / 邮箱"
                  :aria-invalid="Boolean(error) && !identifierValid"
                  @input="clearError"
                  autofocus
                />
                <p class="login-hint">
                  {{
                    phoneLike
                      ? '将向该手机号发送短信验证码。'
                      : '将向该邮箱发送验证码（含垃圾箱）；不会公开展示。'
                  }}
                </p>
              </div>

              <button
                class="btn btn-primary btn-block login-submit"
                type="submit"
                :disabled="sending || cooldownForCurrent"
              >
                {{
                  cooldownForCurrent
                    ? `请 ${cooldown} 秒后再试`
                    : sending
                      ? '发送中…'
                      : phoneLike
                        ? '获取短信验证码'
                        : '获取邮箱验证码'
                }}
              </button>
            </template>

            <template v-else>
              <div class="login-sent">
                <span class="login-sent__text">
                  {{ channelLabel }}验证码已发送至 <strong>{{ sentTo }}</strong>
                </span>
                <button class="link-btn" type="button" @click="changeIdentifier">更换</button>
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

              <button
                class="btn btn-primary btn-block login-submit"
                type="submit"
                :disabled="verifying || loginLocked"
              >
                {{
                  loginLocked
                    ? `请 ${loginRetry} 秒后再试`
                    : verifying
                      ? '登录中…'
                      : '验证码登录 / 注册'
                }}
              </button>
              <button
                class="btn btn-block login-resend"
                type="button"
                :disabled="sending || cooldown > 0"
                @click="sendCode"
              >
                {{
                  cooldown > 0
                    ? `重新发送（${cooldown} 秒）`
                    : sending
                      ? '发送中…'
                      : '重新发送验证码'
                }}
              </button>
            </template>
          </template>

          <template v-else>
            <div class="login-field">
              <label class="login-label" for="student-password-identifier">手机号或邮箱</label>
              <input
                id="student-password-identifier"
                v-model="identifier"
                class="input login-input"
                type="text"
                name="username"
                autocomplete="username"
                autocapitalize="none"
                spellcheck="false"
                maxlength="254"
                placeholder="手机号 / 邮箱"
                :aria-invalid="Boolean(error) && !identifierValid"
                @input="clearError"
                autofocus
              />
            </div>

            <div class="login-field">
              <label class="login-label" for="student-password">登录密码</label>
              <div class="password-wrap">
                <input
                  id="student-password"
                  v-model="password"
                  class="input login-input login-input--password"
                  :type="showPassword ? 'text' : 'password'"
                  name="password"
                  autocomplete="current-password"
                  maxlength="72"
                  placeholder="请输入登录密码"
                  :aria-invalid="Boolean(error)"
                  @input="clearError"
                />
                <button
                  class="password-toggle"
                  type="button"
                  :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                  :aria-pressed="showPassword"
                  @click="showPassword = !showPassword"
                >
                  {{ showPassword ? '隐藏' : '显示' }}
                </button>
              </div>
              <p class="login-hint">
                未设置密码？请先用验证码登录，再到「账号」页设置登录密码。
              </p>
            </div>

            <button
              class="btn btn-primary btn-block login-submit"
              type="submit"
              :disabled="entering || loginLocked"
            >
              {{ loginLocked ? `请 ${loginRetry} 秒后再试` : entering ? '登录中…' : '登录' }}
            </button>
            <p class="mode-hint">
              忘记密码或未设置密码？
              <button class="link-btn" type="button" @click="switchMode('code')">用验证码登录</button>
            </p>
          </template>
        </form>

        <p class="login-card__terms">
          登录即表示你同意：手机号/邮箱仅用于登录验证、意见回复通知与账号安全，不用于其他用途。
        </p>
        <p class="login-card__switch">
          还没有账号？
          <RouterLink :to="registerTarget" class="link-btn">立即注册</RouterLink>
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
  display: none;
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
  max-width: 420px;
}

.login-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-6);
}

.login-card__admin {
  margin-left: auto;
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

.auth-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  margin-top: var(--sp-6);
  border-bottom: 1px solid var(--rule);
}

.auth-tab {
  position: relative;
  min-height: 44px;
  padding: 0 var(--sp-2);
  background: none;
  border: 0;
  color: var(--ink-soft);
  font-size: var(--fs-body);
  cursor: pointer;
}

.auth-tab:hover {
  color: var(--ink);
}

.auth-tab--on {
  color: var(--ink);
  font-weight: 600;
}

.auth-tab--on::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: -1px;
  height: 2px;
  background: var(--ink);
}

.login-form {
  margin-top: var(--sp-5);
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

.password-wrap {
  position: relative;
}

.login-input--password {
  padding-right: 68px;
}

.password-toggle {
  position: absolute;
  top: 50%;
  right: var(--sp-2);
  transform: translateY(-50%);
  min-width: 48px;
  min-height: 34px;
  padding: 0 var(--sp-2);
  background: none;
  border: 0;
  color: var(--indigo);
  font-size: var(--fs-sm);
}

.password-toggle:hover {
  text-decoration: underline;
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

.mode-hint {
  margin-top: var(--sp-4);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.login-card__terms {
  margin-top: var(--sp-5);
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--ink-faint);
}

.login-card__switch {
  margin-top: var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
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
