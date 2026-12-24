<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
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

const identifier = ref('')
const code = ref('')
const password = ref('')
const confirmPassword = ref('')
const showPassword = ref(false)
const error = ref('')
const notice = ref('')
const devCode = ref('')
const sending = ref(false)
const submitting = ref(false)
const cooldown = ref(0)
const sentTo = ref('')
let cooldownTimer: number | undefined

const phoneLike = computed(() => isPhoneLike(identifier.value))
const identifierValid = computed(() => validIdentifier(identifier.value))
const cooldownForCurrent = computed(
  () => cooldown.value > 0 && sentTo.value === normalizeIdentifier(identifier.value),
)
const loginTarget = computed(() => ({
  name: 'student-login',
  query: typeof route.query.redirect === 'string' ? { redirect: route.query.redirect } : {},
}))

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

function passwordError(): string {
  const value = password.value
  if (value.length < 8 || value.length > 64) return '密码需为 8-64 位，且同时包含字母和数字。'
  if (new TextEncoder().encode(value).length > 72) return '密码过长（UTF-8 编码不超过 72 字节）。'
  if (!/[A-Za-z]/.test(value) || !/\d/.test(value)) return '密码需同时包含字母和数字。'
  if (value !== confirmPassword.value) return '两次输入的密码不一致。'
  return ''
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

function onCodeInput(event: Event) {
  const input = event.target as HTMLInputElement
  code.value = input.value.replace(/\D/g, '').slice(0, 6)
}

function clearError() {
  if (error.value) error.value = ''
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
    code.value = ''
    devCode.value = res.devCode || ''
    startCooldown(res.cooldownSeconds ?? 60, target)
    notice.value =
      res.channel === 'sms' ? '验证码已发送，请查收短信。' : '验证码已发送，请查收邮件（含垃圾箱）。'
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) startCooldown(e.retryAfter ?? 60, target)
    error.value = errorMessage(e, '验证码发送失败，请稍后重试')
  } finally {
    sending.value = false
  }
}

async function submit() {
  error.value = ''
  notice.value = ''
  if (!identifierValid.value) {
    error.value = identifierError()
    return
  }
  const target = normalizeIdentifier(identifier.value)
  if (!sentTo.value || sentTo.value !== target) {
    error.value = '请先获取当前手机号/邮箱的验证码。'
    return
  }
  if (!/^\d{6}$/.test(code.value.trim())) {
    error.value = '请输入 6 位数字验证码。'
    return
  }
  const pwdError = passwordError()
  if (pwdError) {
    error.value = pwdError
    return
  }
  if (submitting.value) return
  submitting.value = true
  try {
    const res = await studentApi.register(target, code.value.trim(), password.value)
    const isPhone = isPhoneLike(target)
    auth.loginStudent(res.token, res.refreshToken, isPhone ? '' : target)
    localStorage.setItem(LAST_IDENTIFIER_KEY, target)
    if (!isPhone) localStorage.setItem(LEGACY_EMAIL_KEY, target)
    else localStorage.removeItem(LEGACY_EMAIL_KEY)
    try {
      await auth.loadIdentity()
    } catch {
      // 绑定状态查询失败不阻断注册登录；后续操作仍由后端 403 引导
    }
    await router.replace(safeRedirect(route.query.redirect, '/', isStudentRedirect))
  } catch (e) {
    if (e instanceof ApiError && e.code === 409) {
      localStorage.setItem(LAST_IDENTIFIER_KEY, target)
    }
    error.value = errorMessage(e, '注册失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

onUnmounted(() => window.clearInterval(cooldownTimer))
</script>

<template>
  <div class="register-page">
    <aside class="register-hero">
      <div class="register-hero__top">
        <span class="brand-mark" aria-hidden="true">意见箱</span>
        <span class="register-hero__kicker">CAMPUSVOICE</span>
      </div>
      <div class="register-hero__main">
        <p class="register-hero__eyebrow">校园意见反馈 · 学生端</p>
        <h1 class="register-hero__title">写下第一句，<br />让改变发生。</h1>
        <p class="register-hero__desc">
          用手机号或邮箱创建匿名账号，设置登录密码。注册后可以提交意见、绑定校园身份、参与意见广场。
        </p>
        <ul class="register-hero__points">
          <li><span class="num">01</span>手机号或邮箱注册，验证码验证身份</li>
          <li><span class="num">02</span>设置密码后，可用验证码或密码登录</li>
          <li><span class="num">03</span>匿名提交不公开个人信息，只展示脱敏标识</li>
        </ul>
      </div>
      <p class="register-hero__foot">CampusVoice · 校园意见治理平台</p>
    </aside>

    <main class="register-panel">
      <div class="register-card">
        <div class="register-card__top">
          <span class="brand-mark brand-mark--mobile" aria-hidden="true">意见箱</span>
          <RouterLink to="/admin/login" class="register-card__admin">管理员入口 →</RouterLink>
        </div>

        <p class="register-card__eyebrow">学生端 · 创建账号</p>
        <h2 class="display register-card__title">注册</h2>
        <p class="register-card__lede">
          注册成功后自动登录。验证码 10 分钟内有效；手机号或邮箱将用于登录验证与回复通知。
        </p>

        <InlineNotice v-if="notice" tone="info" class="register-card__notice">{{ notice }}</InlineNotice>
        <InlineNotice v-if="error" tone="error" class="register-card__notice">{{ error }}</InlineNotice>

        <form class="register-form" novalidate @submit.prevent="submit">
          <div class="register-field">
            <label class="register-label" for="register-identifier">手机号或邮箱</label>
            <input
              id="register-identifier"
              v-model="identifier"
              class="input register-input"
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
            <p class="register-hint">
              {{
                phoneLike
                  ? '将向该手机号发送短信验证码。'
                  : '将向该邮箱发送验证码（含垃圾箱）；不会公开展示。'
              }}
            </p>
          </div>

          <div class="register-field">
            <label class="register-label" for="register-code">验证码</label>
            <div class="code-row">
              <input
                id="register-code"
                :value="code"
                class="input register-input code-input"
                type="text"
                name="one-time-code"
                inputmode="numeric"
                pattern="[0-9]*"
                autocomplete="one-time-code"
                maxlength="6"
                placeholder="6 位验证码"
                :aria-invalid="Boolean(error)"
                @input="onCodeInput"
              />
              <button
                class="btn code-send"
                type="button"
                :disabled="sending || cooldownForCurrent"
                @click="sendCode"
              >
                {{
                  cooldownForCurrent
                    ? `${cooldown} 秒`
                    : sending
                      ? '发送中…'
                      : sentTo === normalizeIdentifier(identifier)
                        ? '重新发送'
                        : '获取验证码'
                }}
              </button>
            </div>
            <p v-if="devCode" class="dev-code">
              开发环境验证码：<code>{{ devCode }}</code>
            </p>
          </div>

          <div class="register-field">
            <label class="register-label" for="register-password">设置登录密码</label>
            <div class="password-wrap">
              <input
                id="register-password"
                v-model="password"
                class="input register-input register-input--password"
                :type="showPassword ? 'text' : 'password'"
                name="new-password"
                autocomplete="new-password"
                maxlength="64"
                placeholder="8-64 位，含字母和数字"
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
            <p class="register-hint">密码需为 8-64 位，且同时包含字母和数字。</p>
          </div>

          <div class="register-field">
            <label class="register-label" for="register-confirm">确认密码</label>
            <input
              id="register-confirm"
              v-model="confirmPassword"
              class="input register-input"
              :type="showPassword ? 'text' : 'password'"
              name="new-password"
              autocomplete="new-password"
              maxlength="64"
              placeholder="再次输入密码"
              :aria-invalid="Boolean(error)"
              @input="clearError"
            />
          </div>

          <button class="btn btn-primary btn-block register-submit" type="submit" :disabled="submitting">
            {{ submitting ? '注册中…' : '注册并登录' }}
          </button>
        </form>

        <p class="register-card__switch">
          已有账号？
          <RouterLink :to="loginTarget" class="link-btn">去登录</RouterLink>
        </p>
        <p class="register-card__terms">
          注册即表示你同意：手机号/邮箱仅用于登录验证、意见回复通知与账号安全，不用于其他用途。
        </p>
      </div>
    </main>
  </div>
</template>

<style scoped>
.register-page {
  min-height: 100vh;
  min-height: 100dvh;
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
  background: var(--paper);
}

.register-hero {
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

.register-hero__top {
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

.register-hero__kicker {
  font-size: var(--fs-xs);
  letter-spacing: 0.24em;
  color: color-mix(in srgb, var(--paper) 62%, transparent);
}

.register-hero__main {
  max-width: 520px;
}

.register-hero__eyebrow {
  font-size: var(--fs-sm);
  letter-spacing: 0.14em;
  color: color-mix(in srgb, var(--paper) 68%, transparent);
}

.register-hero__title {
  margin-top: var(--sp-4);
  font-family: var(--font-display);
  font-size: clamp(32px, 3.6vw, 48px);
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: 0.02em;
}

.register-hero__desc {
  margin-top: var(--sp-5);
  max-width: 30em;
  color: color-mix(in srgb, var(--paper) 78%, transparent);
  font-size: var(--fs-body);
}

.register-hero__points {
  list-style: none;
  margin: var(--sp-7) 0 0;
  padding: 0;
  border-top: 1px solid color-mix(in srgb, var(--paper) 22%, transparent);
}

.register-hero__points li {
  display: flex;
  align-items: baseline;
  gap: var(--sp-4);
  padding: var(--sp-3) 0;
  border-bottom: 1px solid color-mix(in srgb, var(--paper) 16%, transparent);
  font-size: var(--fs-sm);
  color: color-mix(in srgb, var(--paper) 86%, transparent);
}

.register-hero__points .num {
  font-size: var(--fs-xs);
  letter-spacing: 0.08em;
  color: color-mix(in srgb, var(--paper) 55%, transparent);
}

.register-hero__foot {
  font-size: var(--fs-xs);
  letter-spacing: 0.08em;
  color: color-mix(in srgb, var(--paper) 50%, transparent);
}

.register-panel {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-7) clamp(24px, 5vw, 64px);
}

.register-card {
  width: 100%;
  max-width: 420px;
}

.register-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-5);
}

.register-card__admin {
  margin-left: auto;
  font-size: var(--fs-sm);
  color: var(--ink-soft);
  border-bottom: 0;
}

.register-card__admin:hover {
  color: var(--ink);
}

.register-card__eyebrow {
  font-size: var(--fs-xs);
  letter-spacing: 0.16em;
  color: var(--ink-faint);
}

.register-card__title {
  margin-top: var(--sp-2);
  font-size: clamp(28px, 3vw, 34px);
}

.register-card__lede {
  margin-top: var(--sp-3);
  color: var(--ink-soft);
  font-size: var(--fs-sm);
}

.register-card__notice {
  margin-top: var(--sp-4);
}

.register-form {
  margin-top: var(--sp-5);
}

.register-field {
  margin-bottom: var(--sp-4);
}

.register-label {
  display: block;
  margin-bottom: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.register-input {
  min-height: 48px;
  padding: 12px var(--sp-4);
  font-size: var(--fs-body);
}

.register-input[aria-invalid='true'] {
  border-color: var(--seal);
}

.register-hint {
  margin-top: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}

.code-row {
  display: flex;
  gap: var(--sp-2);
}

.code-row .code-input {
  flex: 1;
  min-width: 0;
  letter-spacing: 0.18em;
  font-variant-numeric: tabular-nums;
}

.code-send {
  flex-shrink: 0;
  min-height: 48px;
  min-width: 108px;
  padding: 0 var(--sp-3);
  font-size: var(--fs-sm);
}

.password-wrap {
  position: relative;
}

.register-input--password {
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

.register-submit {
  margin-top: var(--sp-2);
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

.register-card__switch {
  margin-top: var(--sp-4);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.register-card__terms {
  margin-top: var(--sp-3);
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--ink-faint);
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

@media (max-width: 900px) {
  .register-page {
    grid-template-columns: 1fr;
  }

  .register-hero {
    display: none;
  }

  .register-panel {
    align-items: flex-start;
    padding: calc(var(--sp-5) + env(safe-area-inset-top)) var(--sp-4)
      calc(var(--sp-7) + env(safe-area-inset-bottom));
  }

  .brand-mark--mobile {
    display: inline-flex;
  }

  .register-card {
    max-width: 440px;
    margin: 0 auto;
  }
}

@media (max-width: 360px) {
  .code-row {
    flex-wrap: wrap;
  }

  .code-send {
    width: 100%;
  }
}
</style>
