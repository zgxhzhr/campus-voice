import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { ApiError } from '@/api/client'
import { isStudentRedirect, safeRedirect } from '@/utils/redirect'
import StudentLayout from '@/layouts/StudentLayout.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'student-login',
      component: () => import('@/views/student/LoginView.vue'),
    },
    {
      path: '/register',
      name: 'student-register',
      component: () => import('@/views/student/RegisterView.vue'),
    },
    {
      path: '/',
      component: StudentLayout,
      children: [
        {
          path: '',
          name: 'student-submit',
          component: () => import('@/views/student/SubmitView.vue'),
          meta: { requiresStudent: true },
        },
        {
          path: 'square',
          name: 'student-square',
          component: () => import('@/views/student/SquareView.vue'),
          meta: { requiresStudent: true },
        },
        {
          path: 'square/:id',
          name: 'student-square-detail',
          component: () => import('@/views/student/DetailView.vue'),
          meta: { requiresStudent: true, fromSquare: true },
        },
        {
          path: 'bind',
          name: 'student-bind',
          component: () => import('@/views/student/BindIdentityView.vue'),
          meta: { requiresStudent: true },
        },
        {
          path: 'account',
          name: 'student-account',
          component: () => import('@/views/student/AccountView.vue'),
          meta: { requiresStudent: true },
        },
        {
          path: 'mine',
          name: 'student-mine',
          component: () => import('@/views/student/MyListView.vue'),
          meta: { requiresStudent: true, requiresBound: true },
        },
        {
          path: 'mine/:id',
          name: 'student-detail',
          component: () => import('@/views/student/DetailView.vue'),
          meta: { requiresStudent: true, requiresBound: true },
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

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  if (to.meta.requiresAdmin && !auth.adminReady) {
    return { name: 'admin-login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'admin-login' && auth.adminReady) {
    return { name: 'admin-queue' }
  }
  if (to.name === 'student-login') {
    if (auth.studentReady) {
      return safeRedirect(to.query.redirect, '/', isStudentRedirect)
    }
    return true
  }
  if (to.name === 'student-register') {
    if (auth.studentReady) {
      return safeRedirect(to.query.redirect, '/', isStudentRedirect)
    }
    return true
  }
  if (to.meta.requiresStudent && !auth.studentReady) {
    return { name: 'student-login', query: { redirect: to.fullPath } }
  }
  if (to.meta.requiresStudent) {
    try {
      await auth.loadIdentity()
    } catch (e) {
      if (e instanceof ApiError && e.code === 403 && e.message.includes('封禁')) {
        await auth.logoutStudent(false)
        return { name: 'student-login', query: { banned: '1' } }
      }
      if (e instanceof ApiError && e.code === 401) {
        await auth.logoutStudent(false)
        return { name: 'student-login', query: { redirect: to.fullPath } }
      }
      // 网络等临时错误不强制跳转，由目标页面自行展示错误
    }
    if (to.meta.requiresBound && auth.identity && !auth.identityBound) {
      return { name: 'student-bind', query: { redirect: to.fullPath } }
    }
  }
  return true
})

export default router
