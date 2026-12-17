<script setup lang="ts">
import 'element-plus/dist/index.css'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AdminQueuePane from '@/components/AdminQueuePane.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const detailOpen = computed(() => route.name === 'admin-dossier')

async function logout() {
  await auth.logoutAdmin()
  await router.push({ name: 'admin-login' })
}
</script>

<template>
  <div class="admin">
    <header class="admin__bar">
      <span class="admin__brand">校园意见反馈</span>
      <span class="admin__role">管理端</span>
      <span class="spacer" />
      <RouterLink to="/" class="admin__link">学生端</RouterLink>
      <button class="admin__logout" type="button" @click="logout">退出</button>
    </header>

    <div class="admin__body" :class="{ 'admin__body--detail': detailOpen }">
      <div class="admin__queue">
        <AdminQueuePane />
      </div>
      <main class="admin__pane">
        <RouterView />
      </main>
    </div>
  </div>
</template>

<style scoped>
.admin {
  height: 100vh;
  height: 100dvh;
  display: flex;
  flex-direction: column;
}

.admin__bar {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-5);
  border-bottom: 1px solid var(--rule-strong);
}

.admin__brand {
  font-family: var(--font-display);
  font-size: 18px;
  font-weight: 600;
}

.admin__role {
  font-size: var(--fs-xs);
  color: var(--ink-faint);
  letter-spacing: 0.06em;
}

.admin__link,
.admin__logout {
  font-size: var(--fs-sm);
  color: var(--ink-soft);
  border-bottom: 0;
  background: none;
  border-left: 0;
  border-right: 0;
  border-top: 0;
  padding: 0;
}

.admin__link:hover,
.admin__logout:hover {
  color: var(--ink);
}

.admin__body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 360px 1fr;
  grid-template-rows: minmax(0, 1fr);
}

.admin__queue {
  display: flex;
  min-width: 0;
  min-height: 0;
}

.admin__queue > * {
  flex: 1;
  min-width: 0;
}

.admin__pane {
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  background: var(--paper-raised);
}

@media (max-width: 1023px) {
  .admin__body {
    grid-template-columns: 300px 1fr;
  }
}

@media (min-width: 1440px) {
  .admin__body {
    grid-template-columns: 400px 1fr;
  }

  .admin__bar {
    padding-left: var(--sp-6);
    padding-right: var(--sp-6);
  }
}

@media (max-width: 767px) {
  .admin__bar {
    padding: var(--sp-3) var(--sp-4);
    gap: var(--sp-1) var(--sp-3);
  }

  .admin__body {
    grid-template-columns: 1fr;
  }

  .admin__body--detail .admin__queue {
    display: none;
  }

  .admin__body:not(.admin__body--detail) .admin__pane {
    display: none;
  }
}
</style>
