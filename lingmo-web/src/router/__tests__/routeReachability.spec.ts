import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { createPinia, setActivePinia } from 'pinia'
import { describe, expect, it, vi } from 'vitest'
import router from '@/router'
import { useUserStore } from '@/stores/user'
import { AUTH_EXPIRED_EVENT } from '@/utils/http'
import { clearTokens, getAccessToken, setTokens } from '@/utils/token'

function readSrc(rel: string): string {
  // vitest 在 jsdom 环境下 import.meta.url 非 file URL；以项目根（lingmo-web）解析
  return readFileSync(join(process.cwd(), 'src', rel), 'utf-8')
}

/**
 * 路由可达性绊线：审计发现 /ranking 与 /governance/:id 曾无任何站内入口。
 * 新增路由时必须同步补入口，并在此登记例外（公开页/重定向页可豁免并注明原因）。
 */
describe('路由可达性 · 每条业务路由都有站内入口', () => {
  const paths = router.getRoutes().map((r) => r.path)

  it('排行路由仍可直达，且发现页提供发现/排行分段入口（命令面板也保留排行）', () => {
    expect(paths).toContain('/ranking')
    expect(readSrc('views/Discover.vue')).toContain('/ranking')
    expect(readSrc('App.vue')).toContain("router.push('/ranking')")
  })

  it('治理路由存在且工作台书卡提供成本与治理入口', () => {
    expect(paths).toContain('/governance/:id')
    expect(readSrc('views/WorkbenchView.vue')).toContain('@govern')
    expect(readSrc('components/base/BookScrollCard.vue')).toContain('governable')
  })

  it('游客可读路由带 public 标记（发现/排行/详情/阅读/作者页）', () => {
    const byPath = new Map(router.getRoutes().map((r) => [r.path, r]))
    for (const p of ['/discover', '/ranking', '/book/:id', '/reader/:id', '/author/:authorId']) {
      expect({ path: p, public: byPath.get(p)?.meta.public }).toEqual({ path: p, public: true })
    }
    // 个人向页面仍需登录
    for (const p of ['/workbench', '/bookshelf', '/profile']) {
      expect({ path: p, public: byPath.get(p)?.meta.public }).not.toEqual({ path: p, public: true })
    }
  })

  it('其余核心路由继续存在（防误删）', () => {
    for (const p of ['/workbench', '/bookshelf', '/discover', '/profile', '/knowledgeBaseList', '/login', '/register']) {
      expect(paths).toContain(p)
    }
  })

  it('已登录用户访问 / 仍停留在公开首页 welcome，不强跳 /workbench', async () => {
    setTokens({ access_token: 'fake-access', refresh_token: 'fake-refresh', userId: 7 })
    try {
      await router.push('/')
      expect(router.currentRoute.value.path).toBe('/')
      expect(router.currentRoute.value.name).toBe('welcome')
    } finally {
      clearTokens()
    }
  })

  it('存储中已有新令牌时派发 AUTH_EXPIRED_EVENT 不清令牌、不登出且不跳转', async () => {
    setActivePinia(createPinia())
    const userStore = useUserStore()
    userStore.login({ access_token: 'fresh-access', refresh_token: 'fresh-refresh', userId: 7 })
    try {
      await router.push('/workbench')
      expect(router.currentRoute.value.name).toBe('workbench')
      window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))
      await Promise.resolve()
      expect(getAccessToken()).toBe('fresh-access')
      expect(userStore.isLoggedIn).toBe(true)
      expect(router.currentRoute.value.path).toBe('/workbench')
      expect(router.currentRoute.value.name).toBe('workbench')
    } finally {
      clearTokens()
      setActivePinia(undefined)
    }
  })

  it('受保护路由下令牌清空后派发 AUTH_EXPIRED_EVENT：同步登出并跳回登录页保留 redirect', async () => {
    setActivePinia(createPinia())
    const userStore = useUserStore()
    userStore.login({ access_token: 'a', refresh_token: 'r', userId: 7 })
    expect(userStore.isLoggedIn).toBe(true)
    try {
      await router.push('/workbench')
      expect(router.currentRoute.value.path).toBe('/workbench')
      clearTokens()
      window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))
      expect(userStore.isLoggedIn).toBe(false)
      expect(getAccessToken()).toBeNull()
      await vi.waitFor(() => {
        expect(router.currentRoute.value.name).toBe('login')
        expect(router.currentRoute.value.query.redirect).toBe('/workbench')
      })
    } finally {
      clearTokens()
      setActivePinia(undefined)
    }
  })

  it('公开首页 / 下令牌清空后派发 AUTH_EXPIRED_EVENT：同步登出但停留在 /', async () => {
    setActivePinia(createPinia())
    const userStore = useUserStore()
    userStore.login({ access_token: 'a', refresh_token: 'r', userId: 7 })
    expect(userStore.isLoggedIn).toBe(true)
    try {
      await router.push('/')
      expect(router.currentRoute.value.name).toBe('welcome')
      clearTokens()
      window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))
      await Promise.resolve()
      expect(userStore.isLoggedIn).toBe(false)
      expect(getAccessToken()).toBeNull()
      expect(router.currentRoute.value.path).toBe('/')
      expect(router.currentRoute.value.name).toBe('welcome')
    } finally {
      clearTokens()
      setActivePinia(undefined)
    }
  })

  it('Pinia 未初始化时派发 AUTH_EXPIRED_EVENT 不抛错', async () => {
    await router.push('/login')
    setActivePinia(undefined)
    expect(() => window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))).not.toThrow()
  })
})
