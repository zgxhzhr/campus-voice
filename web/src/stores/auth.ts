import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { clearTokens, getToken, setTokens } from '@/api/client'

const EMAIL_KEY = 'cv.student.email'

export const useAuthStore = defineStore('auth', () => {
  const studentToken = ref<string | null>(getToken('student'))
  const adminToken = ref<string | null>(getToken('admin'))
  const studentEmail = ref<string>(localStorage.getItem(EMAIL_KEY) || '')

  const studentReady = computed(() => Boolean(studentToken.value))
  const adminReady = computed(() => Boolean(adminToken.value))

  function loginStudent(token: string, refreshToken: string, email: string) {
    setTokens('student', token, refreshToken)
    studentToken.value = token
    studentEmail.value = email
    localStorage.setItem(EMAIL_KEY, email)
  }

  function logoutStudent() {
    clearTokens('student')
    studentToken.value = null
    studentEmail.value = ''
    localStorage.removeItem(EMAIL_KEY)
  }

  function loginAdmin(token: string, refreshToken: string) {
    setTokens('admin', token, refreshToken)
    adminToken.value = token
  }

  function logoutAdmin() {
    clearTokens('admin')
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
