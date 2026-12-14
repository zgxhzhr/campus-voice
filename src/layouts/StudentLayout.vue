<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const onSubmit = computed(() => route.name === 'student-submit')
</script>

<template>
  <div class="shell">
    <header class="bar">
      <RouterLink to="/" class="bar__brand">校园意见反馈</RouterLink>
      <span class="spacer" />
      <RouterLink v-if="!onSubmit" to="/" class="bar__link">提一条</RouterLink>
      <RouterLink v-else-if="auth.studentReady" to="/mine" class="bar__link">我的意见</RouterLink>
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
