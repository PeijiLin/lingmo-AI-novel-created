// 用户登录态（Pinia）
import { defineStore } from 'pinia'
import {
  clearTokens,
  getAccessToken,
  getAuthorId,
  getUserId,
  isAuthenticated,
  setAuthorId,
  setTokens,
} from '@/utils/token'
import type { TokenPair } from '@/utils/token'
import { migrateGuestScope } from '@/utils/localScope'

export const useUserStore = defineStore('user', {
  state: () => ({
    accessToken: getAccessToken() || '',
    userId: getUserId(),
    isLoggedIn: isAuthenticated(),
    authorId: getAuthorId(),
  }),

  getters: {
    isAuthed: (state) => state.isLoggedIn,
  },

  actions: {
    login(data: TokenPair) {
      const previousUserId = getUserId()
      this.accessToken = data.access_token
      this.userId = data.userId
      this.isLoggedIn = true
      setTokens(data)
      // DEF-08：账号切换或游客→登录时，把游客作用域的本地阅读数据并入新账号
      if (previousUserId !== data.userId) migrateGuestScope()
    },

    setAuthor(authorId: number | null) {
      this.authorId = authorId
      setAuthorId(authorId)
    },

    logout() {
      this.accessToken = ''
      this.userId = null
      this.isLoggedIn = false
      this.authorId = null
      clearTokens()
    },
  },
})
