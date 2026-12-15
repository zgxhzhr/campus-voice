<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminApi } from '@/api'
import { useAuthStore } from '@/stores/auth'
import InlineNotice from '@/components/InlineNotice.vue'
import { errorMessage } from '@/utils/errors'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const username = ref('')
const password = ref('')
const error = ref('')
const pending = ref(false)
const showDevHint = import.meta.env.DEV && import.meta.env.VITE_USE_MOCK !== 'false'

async function submit() {
  error.value = ''
  if (!username.value || !password.value) {
    error.value = '请填写账号和密码。'
    return
  }
  pending.value = true
  try {
    const res = await adminApi.login(username.value, password.value)
    auth.loginAdmin(res.token, res.refreshToken)
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/admin'
    await router.replace(redirect)
  } catch (e) {
    error.value = errorMessage(e, '登录失败')
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="login">
    <div class="login__box enter">
      <p class="login__brand">校园意见反馈</p>
      <h1 class="display login__title">管理端登录</h1>
      <p class="lede login__lede">处理学生提交的意见，确认 AI 判断，回复并归档。</p>

      <form class="login__form" @submit.prevent="submit">
        <label class="field">
          <span class="field-label">账号</span>
          <input v-model="username" class="input" autocomplete="username" />
        </label>
        <label class="field">
          <span class="field-label">密码</span>
          <input v-model="password" type="password" class="input" autocomplete="current-password" />
        </label>

        <InlineNotice v-if="error" tone="error">{{ error }}</InlineNotice>

        <button class="btn btn-primary btn-block" type="submit" :disabled="pending">
          {{ pending ? '登录中…' : '登录' }}
        </button>
      </form>

      <p v-if="showDevHint" class="faint login__hint">开发环境模拟账号：admin / admin123</p>
      <RouterLink to="/" class="login__back">返回学生端</RouterLink>
    </div>
  </div>
</template>

<style scoped>
.login {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: var(--sp-5);
}

.login__box {
  width: 100%;
  max-width: 380px;
}

.login__brand {
  font-size: var(--fs-sm);
  color: var(--ink-faint);
  letter-spacing: 0.06em;
}

.login__title {
  margin-top: var(--sp-2);
}

.login__lede {
  margin-top: var(--sp-2);
  font-size: var(--fs-sm);
}

.login__form {
  margin-top: var(--sp-6);
}

.login__form .btn {
  margin-top: var(--sp-4);
}

.login__hint {
  margin-top: var(--sp-4);
}

.login__back {
  display: inline-block;
  margin-top: var(--sp-5);
  font-size: var(--fs-sm);
}

@media (max-width: 480px) {
  .login {
    padding: var(--sp-4);
  }

  .login__box {
    max-width: 100%;
  }
}
</style>
