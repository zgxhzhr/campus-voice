<script setup lang="ts">
import { computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { handleStudentForbidden } from '@/utils/errors'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const onSubmit = computed(() => route.name === 'student-submit')
const showBindLink = computed(
  () => auth.studentReady && Boolean(auth.identity) && !auth.identityBound,
)

async function logout() {
  await auth.logoutStudent()
  await router.push({ name: 'student-login' })
}

watch(
  () => auth.studentReady,
  (ready) => {
    if (ready && !auth.identity) {
      void auth.loadIdentity().catch((e) => {
        handleStudentForbidden(e, router)
      })
    }
  },
  { immediate: true },
)
</script>

<template>
  <div class="shell">
    <header class="bar">
      <RouterLink to="/" class="bar__brand">校园意见反馈</RouterLink>
      <nav class="bar__nav" aria-label="主导航">
        <RouterLink to="/square" class="bar__link">意见广场</RouterLink>
        <RouterLink v-if="!onSubmit" to="/" class="bar__link">提一条</RouterLink>
        <RouterLink v-if="auth.studentReady" to="/mine" class="bar__link">我的意见</RouterLink>
        <RouterLink v-if="auth.studentReady" to="/account" class="bar__link">账号</RouterLink>
        <RouterLink
          v-if="showBindLink"
          :to="{ name: 'student-bind', query: { redirect: route.fullPath } }"
          class="bar__link bar__bind"
        >
          完成身份绑定
        </RouterLink>
        <span
          v-else-if="auth.identityBound && auth.identity?.displayCode"
          class="bar__code num"
          :title="'匿名展示码'"
        >
          {{ auth.identity.displayCode }}
        </span>
        <button
          v-if="auth.studentReady"
          type="button"
          class="bar__link bar__logout"
          @click="logout"
        >
          退出
        </button>
      </nav>
    </header>

    <main class="main">
      <RouterView />
    </main>
  </div>
</template>

<style scoped>
.shell {
  --shell-max: 560px;
  min-height: 100vh;
  display: flex;
  flex-direction: column;
}

.bar {
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  max-width: var(--shell-max);
  width: 100%;
  margin: 0 auto;
  padding: var(--sp-4) var(--sp-4);
  border-bottom: 1px solid var(--rule);
}

.bar__nav {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--sp-2) var(--sp-3);
  margin-left: auto;
  min-width: 0;
}

.bar__brand {
  color: var(--ink);
  font-weight: 600;
  border-bottom: 0;
}

.bar__link {
  font-size: var(--fs-sm);
  border-bottom: 0;
}

.bar__logout {
  padding: 0;
  background: none;
  border: 0;
  color: var(--ink-soft);
  cursor: pointer;
}

.bar__logout:hover {
  color: var(--ink);
}

.bar__bind {
  color: var(--seal);
  border-bottom: 1px dashed color-mix(in srgb, var(--seal) 50%, transparent);
}

.bar__code {
  font-size: var(--fs-xs);
  color: var(--ink-faint);
  letter-spacing: 0.04em;
}

.main {
  flex: 1;
  width: 100%;
  max-width: var(--shell-max);
  margin: 0 auto;
  padding: var(--sp-7) var(--sp-4) var(--sp-8);
}

@media (min-width: 1024px) {
  .shell {
    --shell-max: 760px;
  }

  .bar {
    padding: var(--sp-4) var(--sp-5);
  }

  .main {
    padding: var(--sp-7) var(--sp-5) var(--sp-8);
  }
}

@media (max-width: 640px) {
  .bar {
    flex-wrap: wrap;
    gap: var(--sp-2);
    padding: var(--sp-3) var(--sp-4);
  }

  .bar__brand {
    font-size: 16px;
  }

  .bar__nav {
    width: 100%;
    margin-left: 0;
    justify-content: flex-start;
    gap: var(--sp-2) var(--sp-4);
    padding-top: var(--sp-2);
    border-top: 1px solid var(--rule);
  }

  .main {
    padding: var(--sp-5) var(--sp-4) calc(var(--sp-8) + env(safe-area-inset-bottom));
  }
}
</style>
