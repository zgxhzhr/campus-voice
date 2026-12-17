<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { loadTags } from '@/api/labels'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

/** 刷新 token 也失败时，把界面拉回登录态，而不是停在一堆报错上 */
function onExpired() {
  if (route.path.startsWith('/admin') && route.name !== 'admin-login') {
    void auth.logoutAdmin(false)
    void router.replace({ name: 'admin-login', query: { redirect: route.fullPath } })
    return
  }
  if (route.name !== 'student-login') {
    const from = route.fullPath
    void auth.logoutStudent(false)
    void router.replace({ name: 'student-login', query: { redirect: from } })
  }
}

onMounted(() => {
  window.addEventListener('cv:auth-expired', onExpired)
  void loadTags()
})
onUnmounted(() => window.removeEventListener('cv:auth-expired', onExpired))
</script>

<template>
  <RouterView />
</template>
