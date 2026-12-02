import { describe, expect, it } from 'vitest'
import { describeBootstrapResult } from '../wikiBootstrap'

describe('describeBootstrapResult Wiki 初始化结果解释', () => {
  it('没有任何可初始化来源时说明下一步', () => {
    const hint = describeBootstrapResult({ characterPages: 0, worldRulePages: 0, settingChunks: 0 })
    expect(hint.kind).toBe('empty')
    expect(hint.detail).toContain('作品简介')
  })

  it('建了页但没有检索片段时提示 Embedding 不可用', () => {
    const hint = describeBootstrapResult({ characterPages: 0, worldRulePages: 1, settingChunks: 0 })
    expect(hint.kind).toBe('no-chunks')
    expect(hint.detail).toContain('Embedding')
  })

  it('成功时报告重建片段数', () => {
    const hint = describeBootstrapResult({ characterPages: 1, worldRulePages: 1, settingChunks: 3 })
    expect(hint.kind).toBe('ok')
    expect(hint.detail).toContain('3')
  })
})
