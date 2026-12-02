import { describe, expect, it } from 'vitest'
import { isEmbeddingReady } from '../kbCapability'

describe('isEmbeddingReady 入库能力判定', () => {
  it('后端明确说未配置时置灰', () => {
    expect(isEmbeddingReady({ embeddingConfigured: false })).toBe(false)
  })

  it('已配置、未知、探测失败都保持可用（fail-open）', () => {
    expect(isEmbeddingReady({ embeddingConfigured: true })).toBe(true)
    expect(isEmbeddingReady({})).toBe(true)
    expect(isEmbeddingReady(null)).toBe(true)
    expect(isEmbeddingReady(undefined)).toBe(true)
  })
})
