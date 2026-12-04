import { defineStore } from 'pinia'
import { authApi } from '../api'

function readUser() {
  try {
    return JSON.parse(localStorage.getItem('crossnet_user') || 'null')
  } catch {
    return null
  }
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('crossnet_token') || '',
    user: readUser()
  }),
  getters: {
    isLoggedIn: (state) => Boolean(state.token),
    isAdmin: (state) =>
      Boolean(state.user?.permissions?.includes('admin:access')) || state.user?.roleCode === 'ADMIN',
    isApprover: (state) => Boolean(state.user?.permissions?.includes('task:approve')),
    zoneLabel: (state) => state.user?.zoneName || state.user?.zoneCode || '-'
  },
  actions: {
    async login(username, password) {
      const result = await authApi.login({ username, password })
      this.token = result.token
      this.user = result.user
      localStorage.setItem('crossnet_token', result.token)
      localStorage.setItem('crossnet_user', JSON.stringify(result.user))
      return result.user
    },
    async fetchMe() {
      const user = await authApi.me()
      this.user = user
      localStorage.setItem('crossnet_user', JSON.stringify(user))
      return user
    },
    logout() {
      this.token = ''
      this.user = null
      localStorage.removeItem('crossnet_token')
      localStorage.removeItem('crossnet_user')
    }
  }
})