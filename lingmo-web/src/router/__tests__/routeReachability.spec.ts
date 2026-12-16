import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import router from '@/router'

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
      expect(byPath.get(p)?.meta.public, p).toBe(true)
    }
    // 个人向页面仍需登录
    for (const p of ['/workbench', '/bookshelf', '/profile']) {
      expect(byPath.get(p)?.meta.public, p).not.toBe(true)
    }
  })

  it('其余核心路由继续存在（防误删）', () => {
    for (const p of ['/workbench', '/bookshelf', '/discover', '/profile', '/knowledgeBaseList', '/login', '/register']) {
      expect(paths).toContain(p)
    }
  })
})
