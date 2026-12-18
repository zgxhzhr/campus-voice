<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { studentApi } from '@/api'
import { ApiError } from '@/api/client'
import type { StudentAccount } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/utils/errors'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const router = useRouter()

const account = ref<StudentAccount | null>(null)
const loading = ref(true)
const error = ref('')
const notice = ref('')

const newEmail = ref('')
const emailCode = ref('')
const emailDevCode = ref('')
const emailSending = ref(false)
const emailChanging = ref(false)
const emailCooldown = ref(0)
let emailTimer: number | undefined

const oldPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const passwordSaving = ref(false)
const passwordError = ref('')
const passwordNotice = ref('')

const emailStatus = computed(() => {
  if (!account.value) return '加载中…'
  return account.value.hasEmail ? account.value.emailMasked || '已绑定' : '未绑定邮箱'
})
const phoneStatus = computed(() => {
  if (!account.value) return '加载中…'
  return account.value.hasPhone ? account.value.phoneMasked || '已绑定' : '未绑定手机号'
})

function startEmailCooldown(seconds: number) {
  emailCooldown.value = Math.max(1, Math.floor(seconds))
  window.clearInterval(emailTimer)
  emailTimer = window.setInterval(() => {
    emailCooldown.value -= 1
    if (emailCooldown.value <= 0) {
      emailCooldown.value = 0
      window.clearInterval(emailTimer)
    }
  }, 1000)
}

function validEmail(raw: string): boolean {
  const email = raw.trim().toLowerCase()
  return email.length <= 254 && /^[\w.+-]+@[\w-]+(\.[\w-]+)+$/.test(email)
}

function validNewPassword(value: string): string {
  if (value.length < 8 || value.length > 64) return '密码需为 8-64 位，且同时包含字母和数字。'
  if (new TextEncoder().encode(value).length > 72) return '密码过长（UTF-8 编码不超过 72 字节）。'
  if (!/[A-Za-z]/.test(value) || !/\d/.test(value)) return '密码需同时包含字母和数字。'
  return ''
}

async function loadAccount() {
  loading.value = true
  error.value = ''
  try {
    account.value = await studentApi.account()
  } catch (e) {
    error.value = errorMessage(e, '账号信息加载失败')
  } finally {
    loading.value = false
  }
}

async function sendEmailCode() {
  error.value = ''
  notice.value = ''
  const email = newEmail.value.trim().toLowerCase()
  if (!validEmail(email)) {
    error.value = '请输入有效的新邮箱地址，例如 name@school.edu.cn。'
    return
  }
  if (emailSending.value || emailCooldown.value > 0) return
  emailSending.value = true
  try {
    const res = await studentApi.sendChangeEmailCode(email)
    newEmail.value = email
    emailCode.value = ''
    emailDevCode.value = res.devCode || ''
    startEmailCooldown(res.cooldownSeconds ?? 60)
    notice.value = `验证码已发送至 ${email}，请查收邮件（含垃圾箱）。`
  } catch (e) {
    if (e instanceof ApiError && e.code === 429) startEmailCooldown(e.retryAfter ?? 60)
    error.value = errorMessage(e, '验证码发送失败，请稍后重试')
  } finally {
    emailSending.value = false
  }
}

async function changeEmail() {
  error.value = ''
  notice.value = ''
  const email = newEmail.value.trim().toLowerCase()
  if (!validEmail(email)) {
    error.value = '请输入有效的新邮箱地址，例如 name@school.edu.cn。'
    return
  }
  if (!/^\d{6}$/.test(emailCode.value.trim())) {
    error.value = '请输入 6 位数字邮箱验证码。'
    return
  }
  if (emailChanging.value) return
  emailChanging.value = true
  try {
    const res = await studentApi.changeEmail(email, emailCode.value.trim())
    account.value = res
    auth.setStudentEmail(email)
    localStorage.setItem('cv.student.lastEmail', email)
    newEmail.value = ''
    emailCode.value = ''
    emailDevCode.value = ''
    window.clearInterval(emailTimer)
    emailCooldown.value = 0
    notice.value = `邮箱已更新为 ${email}，后续回复通知将发送至新邮箱。`
  } catch (e) {
    error.value = errorMessage(e, '邮箱换绑失败，请检查验证码后重试')
  } finally {
    emailChanging.value = false
  }
}

async function savePassword() {
  passwordError.value = ''
  passwordNotice.value = ''
  const weak = validNewPassword(newPassword.value)
  if (weak) {
    passwordError.value = weak
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    passwordError.value = '两次输入的新密码不一致。'
    return
  }
  if (account.value?.hasPassword && !oldPassword.value) {
    passwordError.value = '请输入当前登录密码。'
    return
  }
  if (passwordSaving.value) return
  passwordSaving.value = true
  try {
    const res = await studentApi.setPassword(
      newPassword.value,
      account.value?.hasPassword ? oldPassword.value : undefined,
    )
    account.value = res
    oldPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
    passwordNotice.value = res.hasPassword
      ? '登录密码已更新，下次可使用手机号/邮箱 + 密码登录。'
      : '登录密码已设置。'
  } catch (e) {
    passwordError.value = errorMessage(e, '密码保存失败，请稍后重试')
  } finally {
    passwordSaving.value = false
  }
}

onMounted(() => {
  void loadAccount()
})

onUnmounted(() => window.clearInterval(emailTimer))
</script>

<template>
  <div class="enter account-view">
    <RouterLink to="/" class="back">返回意见箱</RouterLink>

    <h1 class="display account-view__title">账号与安全</h1>
    <p class="lede account-view__lede">
      管理登录邮箱与登录密码。登录支持手机号或邮箱，可使用验证码或密码；邮箱换绑后回复通知将发送到新邮箱。
    </p>

    <InlineNotice v-if="error" tone="error" class="account-view__notice">{{ error }}</InlineNotice>
    <InlineNotice v-if="notice" tone="info" class="account-view__notice">{{ notice }}</InlineNotice>

    <p v-if="loading" class="faint account-view__loading">正在加载账号信息…</p>

    <template v-else-if="account">
      <section class="account-block" aria-labelledby="account-email-title">
        <header class="account-block__head">
          <h2 id="account-email-title" class="title account-block__title">登录邮箱</h2>
          <span class="account-block__status">{{ emailStatus }}</span>
        </header>
        <p class="account-block__desc">
          {{ account.hasEmail ? '验证码与回复通知会发送到当前邮箱。换绑需要验证新邮箱。' : '当前账号尚未绑定邮箱，绑定后可用于邮箱验证码登录与接收回复通知。' }}
        </p>

        <form class="account-form" novalidate @submit.prevent="changeEmail">
          <div class="field">
            <label class="field-label" for="account-new-email">新邮箱</label>
            <div class="inline-row">
              <input
                id="account-new-email"
                v-model="newEmail"
                class="input"
                type="email"
                name="email"
                inputmode="email"
                autocomplete="email"
                autocapitalize="none"
                spellcheck="false"
                maxlength="254"
                placeholder="name@school.edu.cn"
              />
              <button
                class="btn inline-row__btn"
                type="button"
                :disabled="emailSending || emailCooldown > 0"
                @click="sendEmailCode"
              >
                {{
                  emailCooldown > 0
                    ? `${emailCooldown} 秒`
                    : emailSending
                      ? '发送中…'
                      : '获取验证码'
                }}
              </button>
            </div>
          </div>

          <div class="field">
            <label class="field-label" for="account-email-code">邮箱验证码</label>
            <input
              id="account-email-code"
              v-model="emailCode"
              class="input account-input--code"
              type="text"
              name="email-code"
              inputmode="numeric"
              autocomplete="one-time-code"
              maxlength="6"
              placeholder="6 位数字验证码"
            />
            <p v-if="emailDevCode" class="faint account-dev">开发环境验证码：{{ emailDevCode }}</p>
          </div>

          <button class="btn btn-primary" type="submit" :disabled="emailChanging">
            {{ emailChanging ? '提交中…' : account.hasEmail ? '确认换绑邮箱' : '绑定邮箱' }}
          </button>
        </form>
      </section>

      <section class="account-block" aria-labelledby="account-phone-title">
        <header class="account-block__head">
          <h2 id="account-phone-title" class="title account-block__title">登录手机号</h2>
          <span class="account-block__status">{{ phoneStatus }}</span>
        </header>
        <p class="account-block__desc">
          手机号可用于短信验证码或密码登录。已绑定手机号在完成身份绑定后也会用于展示脱敏身份标识；当前不支持在本页直接更换手机号。
        </p>
        <RouterLink
          v-if="!account.hasPhone"
          :to="{ name: 'student-bind' }"
          class="account-link"
        >
          {{ auth.identityBound ? '手机号已通过身份绑定验证' : '前往身份绑定验证手机号 →' }}
        </RouterLink>
      </section>

      <section class="account-block" aria-labelledby="account-password-title">
        <header class="account-block__head">
          <h2 id="account-password-title" class="title account-block__title">登录密码</h2>
          <span class="account-block__status">{{ account.hasPassword ? '已设置' : '未设置' }}</span>
        </header>
        <p class="account-block__desc">
          {{
            account.hasPassword
              ? '可使用手机号或邮箱 + 登录密码快速登录。修改密码需先验证当前密码。'
              : '当前使用验证码登录。设置登录密码后即可使用密码登录，密码需 8-64 位并同时包含字母和数字。'
          }}
        </p>

        <InlineNotice v-if="passwordError" tone="error" class="account-view__notice">
          {{ passwordError }}
        </InlineNotice>
        <InlineNotice v-if="passwordNotice" tone="info" class="account-view__notice">
          {{ passwordNotice }}
        </InlineNotice>

        <form class="account-form" novalidate @submit.prevent="savePassword">
          <div v-if="account.hasPassword" class="field">
            <label class="field-label" for="account-old-password">当前登录密码</label>
            <input
              id="account-old-password"
              v-model="oldPassword"
              class="input"
              type="password"
              name="current-password"
              autocomplete="current-password"
              maxlength="72"
              placeholder="请输入当前密码"
            />
          </div>

          <div class="field">
            <label class="field-label" for="account-new-password">新密码</label>
            <input
              id="account-new-password"
              v-model="newPassword"
              class="input"
              type="password"
              name="new-password"
              autocomplete="new-password"
              maxlength="64"
              placeholder="8-64 位，同时包含字母和数字"
            />
          </div>

          <div class="field">
            <label class="field-label" for="account-confirm-password">确认新密码</label>
            <input
              id="account-confirm-password"
              v-model="confirmPassword"
              class="input"
              type="password"
              name="confirm-password"
              autocomplete="new-password"
              maxlength="64"
              placeholder="再次输入新密码"
            />
          </div>

          <button class="btn btn-primary" type="submit" :disabled="passwordSaving">
            {{ passwordSaving ? '保存中…' : account.hasPassword ? '修改登录密码' : '设置登录密码' }}
          </button>
        </form>
      </section>
    </template>

    <button class="btn account-view__back" type="button" @click="router.back()">返回上一页</button>
  </div>
</template>

<style scoped>
.account-view__title {
  margin-top: var(--sp-4);
}

.account-view__lede {
  margin-top: var(--sp-3);
  font-size: var(--fs-sm);
}

.account-view__notice {
  margin-top: var(--sp-4);
}

.account-view__loading {
  margin-top: var(--sp-6);
}

.account-block {
  margin-top: var(--sp-7);
  padding-top: var(--sp-5);
  border-top: 1px solid var(--rule-strong);
}

.account-block__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-3);
}

.account-block__title {
  font-size: 18px;
}

.account-block__status {
  font-size: var(--fs-sm);
  color: var(--ink-soft);
  font-variant-numeric: tabular-nums;
}

.account-block__desc {
  margin-top: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.account-form {
  margin-top: var(--sp-4);
}

.account-form .field {
  margin-bottom: var(--sp-4);
}

.inline-row {
  display: flex;
  gap: var(--sp-2);
}

.inline-row .input {
  flex: 1;
  min-width: 0;
}

.inline-row__btn {
  flex-shrink: 0;
  min-height: 44px;
  padding: 0 var(--sp-3);
  font-size: var(--fs-sm);
}

.account-input--code {
  max-width: 220px;
  letter-spacing: 0.2em;
  font-variant-numeric: tabular-nums;
}

.account-dev {
  margin-top: var(--sp-2);
}

.account-link {
  display: inline-block;
  margin-top: var(--sp-3);
  font-size: var(--fs-sm);
}

.account-view__back {
  margin-top: var(--sp-7);
  min-height: 40px;
  font-size: var(--fs-sm);
}

@media (max-width: 480px) {
  .inline-row {
    flex-wrap: wrap;
  }

  .inline-row .input {
    flex-basis: 100%;
  }

  .account-input--code {
    max-width: 100%;
  }
}
</style>
