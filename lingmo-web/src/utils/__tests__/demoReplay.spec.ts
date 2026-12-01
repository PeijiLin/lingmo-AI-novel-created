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
})
