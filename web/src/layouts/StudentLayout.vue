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
      <span class="spacer" />
      <RouterLink to="/square" class="bar__link">意见广场</RouterLink>
      <RouterLink v-if="!onSubmit" to="/" class="bar__link">提一条</RouterLink>
      <RouterLink v-if="auth.studentReady" to="/mine" class="bar__link">我的意见</RouterLink>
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
    </header>

    <main class="main">
      <RouterView />
    </main>
  </div>
</template>

<style scoped>
.shell {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
}

.bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-3);
  max-width: 560px;
  width: 100%;
  margin: 0 auto;
  padding: var(--sp-4) var(--sp-4);
  border-bottom: 1px solid var(--rule);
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
  max-width: 560px;
  margin: 0 auto;
  padding: var(--sp-7) var(--sp-4) var(--sp-8);
}

@media (max-width: 480px) {
  .main {
    padding-top: var(--sp-6);
  }
}
</style>
