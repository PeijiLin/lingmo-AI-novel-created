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
    expect(steps[1].round).toBe(1)
    expect(steps[1].createdAt).toBe('2026-12-12T10:07:18Z')
  })

  it('同一阶段的每一轮都保留，按轮次升序且键唯一', () => {
    const steps = buildReplaySteps([
      { stage: 'CRITIC', round: 3, tokens: 7016, createdAt: '2026-12-18T08:02:17Z' },
      { stage: 'WRITING', round: 3, tokens: 6100, createdAt: '2026-12-18T08:01:14Z' },
      { stage: 'CRITIC', round: 1, tokens: 11284, createdAt: '2026-12-18T07:57:43Z' },
      { stage: 'WRITING', round: 1, tokens: 6514, createdAt: '2026-12-18T07:55:49Z' },
      { stage: 'WRITING', round: 2, tokens: 3501, createdAt: '2026-12-18T07:57:59Z' },
      { stage: 'CRITIC', round: 2, tokens: 15294, createdAt: '2026-12-18T08:00:57Z' },
      { stage: 'PLANNING', round: 1, tokens: 300, createdAt: '2026-12-18T07:55:00Z' },
    ])
    expect(steps.map((s) => `${s.code}:${s.round}`)).toEqual([
      'PLANNING:1',
      'WRITING:1',
      'CRITIC:1',
      'WRITING:2',
      'CRITIC:2',
      'WRITING:3',
      'CRITIC:3',
    ])
    expect(new Set(steps.map((s) => s.key)).size).toBe(steps.length)
    expect(steps.find((s) => s.code === 'CRITIC' && s.round === 1)?.tokens).toBe(11284)
  })
})
