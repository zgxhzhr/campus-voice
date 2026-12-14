import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import StudentLayout from '@/layouts/StudentLayout.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      component: StudentLayout,
      children: [
        {
          path: '',
          name: 'student-submit',
          component: () => import('@/views/student/SubmitView.vue'),
        },
        {
          path: 'mine',
          name: 'student-mine',
          component: () => import('@/views/student/MyListView.vue'),
          meta: { requiresStudent: true },
        },
        {
          path: 'mine/:id',
          name: 'student-detail',
          component: () => import('@/views/student/DetailView.vue'),
          meta: { requiresStudent: true },
        },
      ],
    },
    {
      path: '/admin/login',
      name: 'admin-login',
      component: () => import('@/views/admin/LoginView.vue'),
    },
    {
      path: '/admin',
      component: () => import('@/layouts/AdminLayout.vue'),
      meta: { requiresAdmin: true },
      children: [
        {
          path: '',
          name: 'admin-queue',
          component: () => import('@/views/admin/QueueIndexView.vue'),
        },
        {
          path: 'feedback/:id',
          name: 'admin-dossier',
          component: () => import('@/views/admin/DossierView.vue'),
        },
      ],
    },
  ],
})

router.beforeEach((to) => {
  const auth = useAuthStore()

  if (to.meta.requiresAdmin && !auth.adminReady) {
    return { name: 'admin-login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'admin-login' && auth.adminReady) {
    return { name: 'admin-queue' }
  }
  if (to.meta.requiresStudent && !auth.studentReady) {
    return { name: 'student-submit', query: { needAuth: '1' } }
  }
  return true
})

export default router
