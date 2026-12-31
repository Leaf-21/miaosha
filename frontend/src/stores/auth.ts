import { defineStore } from 'pinia'
import { api } from '@/lib/api'
import type { UserVO } from '@/lib/types'

/** 登录会话（token + user，持久化在 localStorage） */
export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: api.getToken(),
    user: api.getUser() as UserVO | null
  }),
  getters: {
    loggedIn: (state) => !!state.token,
    isAdmin: (state) => !!state.user && state.user.role === 1
  },
  actions: {
    saveSession(token: string, user: UserVO) {
      api.saveSession(token, user)
      this.token = token
      this.user = user
    },
    clearSession() {
      api.clearSession()
      this.token = ''
      this.user = null
    },
    async logout() {
      try {
        await api.post('/api/auth/logout')
      } catch {
        /* ignore */
      }
      this.clearSession()
      location.assign('/')
    }
  }
})
