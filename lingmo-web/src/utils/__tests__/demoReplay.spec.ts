import { describe, expect, it } from 'vitest'
import { buildReplaySteps } from '../demoReplay'

describe('demoReplay', () => {
  it('按固定顺序排序并跳过空阶段', () => {
    const steps = buildReplaySteps([
      { stage: 'POLISHING', text: '润色稿' },
      { stage: 'WRITING', text: '初稿' },
    ])
    expect(steps.map((s) => s.code)).toEqual(['WRITING', 'POLISHING'])
  })
  it('空数组返回 []', () => {
    expect(buildReplaySteps([])).toEqual([])
  })

  it('真实产物形状（无正文、带轮次/tokens）也能生成回放步并按 PLANNING→WRITING 排序', () => {
    // 接口 artifact 实际字段：stage/round/tokens/createdAt，不含 text（不含正文，见运行详情）
    const steps = buildReplaySteps([
      { stage: 'WRITING', round: 1, tokens: 856, createdAt: '2026-12-12T10:07:18Z' },
      { stage: 'PLANNING', round: 1, tokens: 120, createdAt: '2026-12-12T10:06:00Z' },
    ])
    expect(steps.map((s) => s.code)).toEqual(['PLANNING', 'WRITING'])
    expect(steps[1].label).toBe('落笔')
    expect(steps[1].text).toContain('856')
  })
})
