<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminApi } from '@/api'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/utils/errors'
import { isAdminRedirect, safeRedirect } from '@/utils/redirect'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const REMEMBER_KEY = 'cv.admin.rememberUsername'
const storedUsername = localStorage.getItem(REMEMBER_KEY) || ''

const username = ref(storedUsername)
const password = ref('')
const remember = ref(Boolean(storedUsername))
const showPassword = ref(false)
const capsLock = ref(false)
const error = ref('')
const invalidField = ref<'username' | 'password' | null>(null)
const pending = ref(false)
const retryAfter = ref(0)
let timer: number | undefined

const showDevHint = import.meta.env.DEV && import.meta.env.VITE_USE_MOCK !== 'false'
const locked = computed(() => retryAfter.value > 0)
const submitLabel = computed(() => {
  if (pending.value) return '登录中…'
  if (locked.value) return `请 ${retryAfter.value} 秒后再试`
  return '登录'
})

function startCountdown(seconds: number) {
  retryAfter.value = Math.max(1, Math.ceil(seconds))
  window.clearInterval(timer)
  timer = window.setInterval(() => {
    retryAfter.value -= 1
    if (retryAfter.value <= 0) {
      retryAfter.value = 0
      window.clearInterval(timer)
    }
  }, 1000)
}

function clearError() {
  if (error.value) {
    error.value = ''
    invalidField.value = null
  }
}

function onCaps(event: KeyboardEvent) {
  if (typeof event.getModifierState === 'function') {
    capsLock.value = event.getModifierState('CapsLock')
  }
}

async function submit() {
  error.value = ''
  invalidField.value = null
  const name = username.value.trim()
  const pwd = password.value
  if (!name) {
    invalidField.value = 'username'
    error.value = '请输入管理员账号。'
    return
  }
  if (name.length > 64) {
    invalidField.value = 'username'
    error.value = '账号不超过 64 个字符。'
    return
  }
  if (!pwd) {
    invalidField.value = 'password'
    error.value = '请输入登录密码。'
    return
  }
  if (new TextEncoder().encode(pwd).length > 72) {
    invalidField.value = 'password'
    error.value = '密码长度超出限制。'
    return
  }
  if (pending.value || locked.value) return

  pending.value = true
  try {
    const res = await adminApi.login(name, pwd)
    auth.loginAdmin(res.token, res.refreshToken)
    if (remember.value) localStorage.setItem(REMEMBER_KEY, name)
    else localStorage.removeItem(REMEMBER_KEY)
    password.value = ''
    const target = safeRedirect(route.query.redirect, '/admin', isAdminRedirect)
    await router.replace(target)
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) {
      startCountdown(e.retryAfter ?? 60)
    }
    error.value = errorMessage(e, '登录失败，请稍后重试。')
  } finally {
    pending.value = false
  }
}

onUnmounted(() => window.clearInterval(timer))
</script>

<template>
  <div class="login-page login-page--admin">
    <aside class="login-hero">
      <div class="login-hero__top">
        <span class="brand-mark brand-mark--seal" aria-hidden="true">管理端</span>
        <span class="login-hero__kicker">CAMPUSVOICE · ADMIN</span>
      </div>
      <div class="login-hero__main">
        <p class="login-hero__eyebrow">校园意见反馈 · 管理端</p>
        <h1 class="login-hero__title">让每一条意见，<br />都有回音。</h1>
        <p class="login-hero__desc">
          确认 AI 分类与情绪判断，回复学生意见，撤销已发布内容并进入公示期，维护校园意见治理秩序。
        </p>
        <ul class="login-hero__points">
          <li><span class="num">01</span>待办队列按代催权重排序</li>
          <li><span class="num">02</span>回复草稿需人工确认后发送</li>
          <li><span class="num">03</span>所有治理操作写入审计日志</li>
        </ul>
      </div>
      <p class="login-hero__foot">仅限授权管理员使用 · 请勿共享账号</p>
    </aside>

    <main class="login-panel">
      <div class="login-card">
        <div class="login-card__top">
          <span class="brand-mark brand-mark--mobile" aria-hidden="true">管理端</span>
          <RouterLink to="/login" class="login-card__switch">返回学生端 →</RouterLink>
        </div>

        <p class="login-card__eyebrow">管理端 · 安全登录</p>
        <h2 class="display login-card__title">管理员登录</h2>
        <p class="login-card__lede">
          使用管理员账号与密码登录。连续失败 5 次将临时锁定账号，请确认密码后再试。
        </p>

        <InlineNotice v-if="error" tone="error" class="login-card__notice">{{ error }}</InlineNotice>

        <form class="login-form" novalidate @submit.prevent="submit">
          <div class="login-field">
            <label class="login-label" for="admin-username">管理员账号</label>
            <input
              id="admin-username"
              v-model="username"
              class="input login-input"
              :class="{ 'login-input--invalid': invalidField === 'username' }"
              type="text"
              name="username"
              autocomplete="username"
              autocapitalize="none"
              spellcheck="false"
              maxlength="64"
              placeholder="请输入账号"
              :aria-invalid="invalidField === 'username'"
              @input="clearError"
              autofocus
            />
          </div>

          <div class="login-field">
            <div class="login-label-row">
              <label class="login-label" for="admin-password">登录密码</label>
              <span v-if="capsLock" class="caps-hint" role="status">大写锁定已开启</span>
            </div>
            <div class="password-wrap">
              <input
                id="admin-password"
                v-model="password"
                class="input login-input login-input--password"
                :class="{ 'login-input--invalid': invalidField === 'password' }"
                :type="showPassword ? 'text' : 'password'"
                name="password"
                autocomplete="current-password"
                maxlength="72"
                placeholder="请输入密码"
                :aria-invalid="invalidField === 'password'"
                @input="clearError"
                @keydown="onCaps"
                @keyup="onCaps"
                @blur="capsLock = false"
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
          </div>

          <div class="login-options">
            <label class="remember">
              <input v-model="remember" type="checkbox" />
              <span>记住账号</span>
            </label>
            <span class="login-options__hint">连续失败 5 次锁定 30 分钟</span>
          </div>

          <button
            class="btn btn-primary btn-block login-submit"
            type="submit"
            :disabled="pending || locked"
          >
            {{ submitLabel }}
          </button>
        </form>

        <p class="login-card__terms">
          登录状态仅保存在本机浏览器；退出登录会立即吊销服务端会话。请勿在公共设备勾选“记住账号”。
        </p>

        <div v-if="showDevHint" class="dev-hint">
          <span class="dev-hint__label">演示环境</span>
          <span>模拟账号：<code>admin</code> / <code>Campus@2026</code></span>
        </div>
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
    radial-gradient(circle at 82% 10%, color-mix(in srgb, var(--seal) 22%, transparent), transparent 44%),
    linear-gradient(160deg, var(--ink), color-mix(in srgb, var(--ink) 76%, #000));
  color: var(--paper);
}

.login-page--admin .login-hero {
  border-right: 1px solid var(--rule-strong);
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
}

.brand-mark--seal {
  border-color: color-mix(in srgb, var(--seal) 75%, var(--paper));
  color: color-mix(in srgb, var(--paper) 92%, var(--seal));
  transform: rotate(-2deg);
}

.brand-mark--mobile {
  display: none;
  border-color: var(--seal);
  color: var(--seal);
  transform: rotate(-2deg);
}

.login-hero__kicker {
  font-size: var(--fs-xs);
  letter-spacing: 0.24em;
  color: color-mix(in srgb, var(--paper) 58%, transparent);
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
  color: color-mix(in srgb, var(--paper) 52%, transparent);
}

.login-hero__foot {
  font-size: var(--fs-xs);
  letter-spacing: 0.08em;
  color: color-mix(in srgb, var(--paper) 48%, transparent);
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

.login-card__switch {
  margin-left: auto;
  font-size: var(--fs-sm);
  color: var(--ink-soft);
  border-bottom: 0;
}

.login-card__switch:hover {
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

.login-label-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-2);
}

.login-label {
  display: block;
  margin-bottom: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.caps-hint {
  font-size: var(--fs-xs);
  color: var(--amber);
}

.login-input {
  min-height: 48px;
  padding: 12px var(--sp-4);
  font-size: var(--fs-body);
}

.login-input--invalid {
  border-color: var(--seal);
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

.login-options {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-4);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.remember {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
  cursor: pointer;
  user-select: none;
}

.remember input {
  width: 15px;
  height: 15px;
  accent-color: var(--ink);
}

.login-options__hint {
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}

.login-submit {
  margin-top: var(--sp-1);
}

.login-card__terms {
  margin-top: var(--sp-5);
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--ink-faint);
}

.dev-hint {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-4);
  padding: var(--sp-3);
  border: 1px dashed var(--rule-strong);
  font-size: var(--fs-xs);
  color: var(--ink-soft);
}

.dev-hint__label {
  padding: 1px 6px;
  background: color-mix(in srgb, var(--ink) 8%, transparent);
  color: var(--ink);
  letter-spacing: 0.06em;
}

.dev-hint code {
  padding: 1px 5px;
  border: 1px solid var(--rule);
  background: var(--paper-raised);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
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
