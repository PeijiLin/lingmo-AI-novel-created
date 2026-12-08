import { describe, expect, it } from 'vitest'
import router from '@/router'

describe('router fallback', () => {
  it('未知路径落到 404 页面而不是空白页', () => {
    expect(router.resolve('/definitely-not-a-route').name).toBe('notFound')
  })

  it('404 页面是公开的，未登录也能看到', () => {
    expect(router.resolve('/definitely-not-a-route').meta.public).toBe(true)
  })
})
