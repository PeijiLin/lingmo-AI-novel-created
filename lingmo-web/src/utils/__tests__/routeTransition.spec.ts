import { describe, expect, it } from 'vitest'
import { isTopLevelPath, shouldCover } from '../routeTransition'

describe('routeTransition', () => {
  it('一级页面为单段路径，带 id 的详情页不算', () => {
    expect(isTopLevelPath('/bookshelf')).toBe(true)
    expect(isTopLevelPath('/reader/2')).toBe(false)
    expect(isTopLevelPath('/')).toBe(false)
  })

  it('仅一级页面之间切换时铺纸页，其余跳过', () => {
    expect(shouldCover('/bookshelf', '/discover')).toBe(true)
    expect(shouldCover('/bookshelf', '/reader/2')).toBe(false)
    expect(shouldCover('/reader/2', '/bookshelf')).toBe(false)
    expect(shouldCover('/bookshelf', '/bookshelf')).toBe(false)
  })
})
