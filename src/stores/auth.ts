import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { clearToken, getToken, setToken } from '@/api/client'

const EMAIL_KEY = 'cv.student.email'

export const useAuthStore = defineStore('auth', () => {
  const studentToken = ref<string | null>(getToken('student'))
  const adminToken = ref<string | null>(getToken('admin'))
  const studentEmail = ref<string>(localStorage.getItem(EMAIL_KEY) || '')

  const studentReady = computed(() => Boolean(studentToken.value))
  const adminReady = computed(() => Boolean(adminToken.value))

  function loginStudent(token: string, email: string) {
    setToken('student', token)
    studentToken.value = token
    studentEmail.value = email
    localStorage.setItem(EMAIL_KEY, email)
  }

  function logoutStudent() {
    clearToken('student')
    studentToken.value = null
  }

  function loginAdmin(token: string) {
    setToken('admin', token)
    adminToken.value = token
  }

  function logoutAdmin() {
    clearToken('admin')
    adminToken.value = null
  }

  return {
    studentToken,
    adminToken,
    studentEmail,
    studentReady,
    adminReady,
    loginStudent,
    logoutStudent,
    loginAdmin,
    logoutAdmin,
  }
})
