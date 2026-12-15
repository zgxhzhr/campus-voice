<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { studentApi } from '@/api'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { formatTime } from '@/api/labels'
import { errorMessage, handleStudentForbidden } from '@/utils/errors'
import InlineNotice from '@/components/InlineNotice.vue'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const studentNo = ref('')
const name = ref('')
const phone = ref('')
const code = ref('')
const error = ref('')
const conflict = ref(false)
const notice = ref('')
const devCode = ref('')
const sending = ref(false)
const submitting = ref(false)
const cooldown = ref(0)
let timer: number | undefined

const bound = computed(() => auth.identityBound)
const displayCode = computed(() => auth.identity?.displayCode || '')
const boundAt = computed(() => auth.identity?.boundAt || null)
const redirectTarget = computed(() => {
  const r = typeof route.query.redirect === 'string' ? route.query.redirect : ''
  if (r.startsWith('/') && !r.startsWith('//') && !r.startsWith('/bind')) return r
  return '/mine'
})

function startCooldown(seconds: number) {
  cooldown.value = Math.max(1, Math.floor(seconds))
  window.clearInterval(timer)
  timer = window.setInterval(() => {
    cooldown.value -= 1
    if (cooldown.value <= 0) window.clearInterval(timer)
  }, 1000)
}

function normalizePhone(raw: string): string {
  return raw.replace(/[\s\-()]/g, '').replace(/^(\+86|86)/, '')
}

function validPhone(p: string): boolean {
  return /^1[3-9]\d{9}$/.test(p)
}

function goNext() {
  void router.push(redirectTarget.value)
}

async function sendCode() {
  error.value = ''
  conflict.value = false
  notice.value = ''
  const p = normalizePhone(phone.value)
  if (!validPhone(p)) {
    error.value = '请输入 11 位中国大陆手机号'
    return
  }
  sending.value = true
  try {
    const res = await studentApi.sendSmsCode(p)
    devCode.value = res.devCode || ''
    notice.value = '验证码已发送，请查看短信。'
    startCooldown(res.cooldownSeconds ?? 60)
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    if (e instanceof ApiError && e.code === 429) {
      startCooldown(e.retryAfter ?? 60)
    }
    error.value = errorMessage(e, '验证码发送失败')
  } finally {
    sending.value = false
  }
}

async function submitBind() {
  error.value = ''
  conflict.value = false
  notice.value = ''
  if (!auth.studentReady) {
    error.value = '请先使用邮箱验证码登录'
    return
  }
  const sNo = studentNo.value.trim().toUpperCase()
  const nm = name.value.trim()
  const p = normalizePhone(phone.value)
  const c = code.value.trim()
  if (!/^[0-9A-Za-z_-]{4,32}$/.test(sNo)) {
    error.value = '学号需为 4–32 位字母、数字、_ 或 -'
    return
  }
  if (!/^[\u4e00-\u9fa5a-zA-Z·•]{2,30}$/.test(nm)) {
    error.value = '姓名需为 2–30 位中文或字母'
    return
  }
  if (!validPhone(p)) {
    error.value = '请输入 11 位中国大陆手机号'
    return
  }
  if (!/^\d{6}$/.test(c)) {
    error.value = '请输入 6 位数字短信验证码'
    return
  }
  submitting.value = true
  try {
    const res = await studentApi.bindIdentity({
      studentNo: sNo,
      name: nm,
      phone: p,
      code: c,
    })
    auth.setIdentity(res)
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    if (e instanceof ApiError && e.code === 409) {
      conflict.value = true
      error.value = e.message || '该学号/手机号已绑定其他账号，请更换或联系管理员'
    } else {
      error.value = errorMessage(e, '身份绑定失败')
    }
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  if (auth.studentReady && !auth.identity) {
    void auth.loadIdentity().catch((e) => {
      handleStudentForbidden(e, router)
    })
  }
})

onUnmounted(() => window.clearInterval(timer))
</script>

<template>
  <div class="enter bind">
    <RouterLink to="/" class="back">返回意见箱</RouterLink>

    <h1 class="display bind__title">身份绑定</h1>
    <p class="lede">
      完成学号、姓名与手机号绑定后，才能提交意见、代催和评论。系统只保存不可逆哈希，不保存明文个人信息。
    </p>

    <section v-if="bound" class="bind__done" aria-label="绑定信息">
      <InlineNotice tone="info">
        你已完成身份绑定。这是你的匿名展示码，请记住它。
      </InlineNotice>
      <div class="bind__code">
        <span class="faint">匿名展示码</span>
        <strong class="num bind__code-value">{{ displayCode || 'CV-ANON' }}</strong>
      </div>
      <p v-if="boundAt" class="faint">绑定时间：{{ formatTime(boundAt) }}</p>
      <p class="faint">
        身份绑定完成后不可自行修改；学号与手机号已通过全局限重校验，不对外展示。
      </p>
      <button class="btn btn-primary btn-block" type="button" @click="goNext">继续</button>
    </section>

    <form v-else class="bind__form" @submit.prevent="submitBind">
      <label class="field">
        <span class="field-label">学号</span>
        <input
          v-model="studentNo"
          class="input"
          maxlength="32"
          autocomplete="off"
          placeholder="4–32 位字母/数字/_/-"
        />
      </label>

      <label class="field">
        <span class="field-label">姓名</span>
        <input v-model="name" class="input" maxlength="30" autocomplete="name" placeholder="真实姓名" />
      </label>

      <div class="field">
        <span class="field-label">手机号</span>
        <div class="bind__phone-row">
          <input
            v-model="phone"
            class="input"
            inputmode="tel"
            maxlength="20"
            autocomplete="tel"
            placeholder="11 位中国大陆手机号"
          />
          <button
            class="btn"
            type="button"
            :disabled="sending || cooldown > 0 || submitting"
            @click="sendCode"
          >
            {{ cooldown > 0 ? `${cooldown} 秒` : sending ? '发送中…' : '发送验证码' }}
          </button>
        </div>
        <p v-if="devCode" class="faint bind__hint">开发环境验证码：{{ devCode }}</p>
      </div>

      <label class="field">
        <span class="field-label">短信验证码</span>
        <input
          v-model="code"
          class="input"
          inputmode="numeric"
          maxlength="6"
          autocomplete="one-time-code"
          placeholder="6 位验证码（10 分钟内有效）"
        />
      </label>

      <InlineNotice v-if="notice" tone="info">{{ notice }}</InlineNotice>
      <InlineNotice v-if="error" tone="error" :class="{ 'bind__conflict': conflict }">
        {{ error }}
      </InlineNotice>
      <p v-if="conflict" class="faint bind__hint">
        该学号/手机号已绑定其他账号，请确认填写是否正确，或联系管理员处理。
      </p>

      <button class="btn btn-primary btn-block" type="submit" :disabled="submitting">
        {{ submitting ? '正在绑定…' : '完成身份绑定' }}
      </button>
      <p class="faint bind__foot">
        同一验证码连续输错 5 次会作废，需要重新发送；发送验证码有 60 秒冷却。
      </p>
    </form>
  </div>
</template>

<style scoped>
.back {
  font-size: var(--fs-sm);
}

.bind {
  width: 100%;
}

.bind__title {
  margin-top: var(--sp-4);
}

.bind__form {
  margin-top: var(--sp-5);
}

.bind__phone-row {
  display: flex;
  gap: var(--sp-2);
}

.bind__phone-row .input {
  flex: 1;
  min-width: 0;
}

.bind__hint {
  margin-top: var(--sp-2);
}

.bind__done {
  margin-top: var(--sp-5);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

.bind__code {
  display: flex;
  align-items: baseline;
  gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4);
  border: 1px solid var(--rule);
  background: var(--paper-raised);
  border-radius: var(--radius);
}

.bind__code-value {
  font-size: 22px;
  letter-spacing: 0.08em;
  color: var(--ink);
}

.bind__conflict {
  font-weight: 600;
}

.bind__foot {
  margin-top: var(--sp-3);
  font-size: var(--fs-xs);
  text-align: center;
}

@media (min-width: 720px) {
  .bind {
    max-width: 480px;
    margin-left: auto;
    margin-right: auto;
  }
}

@media (max-width: 480px) {
  .bind__phone-row {
    flex-wrap: wrap;
  }

  .bind__phone-row .btn {
    flex: 1 1 auto;
  }
}

@media (max-width: 360px) {
  .bind__phone-row {
    flex-direction: column;
  }

  .bind__code {
    flex-direction: column;
    gap: var(--sp-1);
  }
}
</style>
