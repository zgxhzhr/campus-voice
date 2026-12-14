<script setup lang="ts">
import 'element-plus/dist/index.css'
import { useRouter } from 'vue-router'
import AdminQueuePane from '@/components/AdminQueuePane.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

function logout() {
  auth.logoutAdmin()
  void router.push({ name: 'admin-login' })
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

    <div class="admin__body">
      <AdminQueuePane />
      <main class="admin__pane">
        <RouterView />
      </main>
    </div>
  </div>
</template>

<style scoped>
.admin {
  height: 100vh;
  display: flex;
  flex-direction: column;
}

.admin__bar {
  display: flex;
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
}

.admin__pane {
  min-width: 0;
  overflow-y: auto;
  background: var(--paper-raised);
}

@media (max-width: 1023px) {
  .admin__body {
    grid-template-columns: 300px 1fr;
  }
}

@media (max-width: 719px) {
  .admin__body {
    grid-template-columns: 1fr;
  }
}
</style>
