import { describe, expect, it } from 'vitest'
import { TOPOLOGY, buildScrollSegments, resolveRunMode, scrollOutcome } from '../pipelineScroll'
import type { StreamStage } from '@/composables/sseReducer'

function started(code: string, index = 1, total = 4): StreamStage {
  return { code, status: 'STARTED', index, total }
}

function revision(code: string, round: number): StreamStage {
  return { code, status: 'REVISION', round }
}

describe('pipelineScroll · 模式拓扑', () => {
  it('四档模式对应期望拓扑', () => {
    expect(TOPOLOGY.FAST).toEqual(['WRITING'])
    expect(TOPOLOGY.STANDARD).toEqual(['WRITING', 'CRITIC'])
    expect(TOPOLOGY.REFINED).toEqual(['PLANNING', 'WRITING', 'CRITIC', 'POLISHING'])
    expect(TOPOLOGY.PRECISE).toEqual(['PLANNING', 'WRITING', 'CRITIC', 'POLISHING'])
  })
})

describe('pipelineScroll · 段落推导', () => {
  it('还没有事件时全部 pending，拓扑外段落折叠', () => {
    const segments = buildScrollSegments('FAST', [], null, 'running')
    expect(segments).toHaveLength(4)
    const writing = segments.find((s) => s.code === 'WRITING')
    expect(writing?.state).toBe('pending')
    expect(writing?.inTopology).toBe(true)
    expect(segments.find((s) => s.code === 'PLANNING')?.inTopology).toBe(false)
    expect(segments.find((s) => s.code === 'CRITIC')?.inTopology).toBe(false)
  })

  it('首个 STARTED 事件定位当前段', () => {
    const segments = buildScrollSegments('REFINED', [started('PLANNING')], null, 'running')
    expect(segments.find((s) => s.code === 'PLANNING')?.state).toBe('active')
    expect(segments.find((s) => s.code === 'WRITING')?.state).toBe('pending')
  })

  it('推进到后段时前段皆为 done', () => {
    const segments = buildScrollSegments(
      'REFINED',
      [started('PLANNING'), started('WRITING', 2), started('CRITIC', 3)],
      null,
      'running',
    )
    expect(segments.find((s) => s.code === 'PLANNING')?.state).toBe('done')
    expect(segments.find((s) => s.code === 'WRITING')?.state).toBe('done')
    expect(segments.find((s) => s.code === 'CRITIC')?.state).toBe('active')
    expect(segments.find((s) => s.code === 'POLISHING')?.state).toBe('pending')
  })

  it('REVISION(WRITING) 回锋：落笔段重新变为 active 并带轮次', () => {
    const segments = buildScrollSegments(
      'STANDARD',
      [started('WRITING'), started('CRITIC', 2, 2), revision('WRITING', 1)],
      null,
      'running',
    )
    expect(segments.find((s) => s.code === 'WRITING')?.state).toBe('active')
    expect(segments.find((s) => s.code === 'WRITING')?.round).toBe(1)
    expect(segments.find((s) => s.code === 'CRITIC')?.state).toBe('done')
  })

  it('回锋轮次取多轮重写的最大值', () => {
    const segments = buildScrollSegments(
      'STANDARD',
      [started('WRITING'), started('CRITIC', 2, 2), revision('WRITING', 1), revision('WRITING', 2)],
      null,
      'running',
    )
    expect(segments.find((s) => s.code === 'WRITING')?.round).toBe(2)
  })

  it('POLISHING 的 REVISION 是整稿替换，不产生回锋轮次', () => {
    const segments = buildScrollSegments(
      'REFINED',
      [started('PLANNING'), started('WRITING', 2), started('CRITIC', 3), started('POLISHING', 4), revision('POLISHING', 1)],
      null,
      'running',
    )
    expect(segments.find((s) => s.code === 'POLISHING')?.state).toBe('active')
    expect(segments.find((s) => s.code === 'WRITING')?.round).toBeUndefined()
  })

  it('outcome 为 done/faded 时全部拓扑段落 done', () => {
    for (const outcome of ['done', 'faded'] as const) {
      const segments = buildScrollSegments(
        'REFINED',
        [started('PLANNING'), started('WRITING', 2)],
        null,
        outcome,
      )
      expect(segments.find((s) => s.code === 'POLISHING')?.state).toBe('done')
    }
  })

  it('异步通道：stages 为空时用 currentStage 定位', () => {
    const segments = buildScrollSegments('REFINED', [], { code: 'CRITIC', status: 'RUNNING' }, 'running')
    expect(segments.find((s) => s.code === 'PLANNING')?.state).toBe('done')
    expect(segments.find((s) => s.code === 'WRITING')?.state).toBe('done')
    expect(segments.find((s) => s.code === 'CRITIC')?.state).toBe('active')
  })

  it('COMPLETED/FAILED 事件不参与定位', () => {
    const segments = buildScrollSegments(
      'STANDARD',
      [started('WRITING'), { code: 'COMPLETED', status: 'COMPLETED' }],
      { code: 'COMPLETED', status: 'COMPLETED' },
      'done',
    )
    expect(segments.find((s) => s.code === 'WRITING')?.state).toBe('done')
    expect(segments.find((s) => s.code === 'CRITIC')?.state).toBe('done')
  })
})

describe('pipelineScroll · 本次运行实际档位', () => {
  it('尚未运行时展示当前选择', () => {
    expect(resolveRunMode(undefined, 'REFINED', false)).toBe('REFINED')
  })

  it('运行后即使改了选择，也保留本次运行的档位', () => {
    expect(resolveRunMode('FAST', 'STANDARD', true)).toBe('FAST')
  })

  it('没有运行快照时回退到当前选择', () => {
    expect(resolveRunMode(undefined, 'PRECISE', true)).toBe('PRECISE')
  })
})

describe('pipelineScroll · 结局判定', () => {
  it('执行中优先', () => {
    expect(scrollOutcome({ running: true, error: null, degraded: false })).toBe('running')
  })

  it('中止收虚线，优先于错误文案', () => {
    expect(scrollOutcome({ running: false, error: '已停止接收结果', degraded: false, aborted: true })).toBe('stopped')
  })

  it('错误断笔', () => {
    expect(scrollOutcome({ running: false, error: '失败', degraded: false })).toBe('broken')
  })

  it('降级完成墨尽', () => {
    expect(scrollOutcome({ running: false, error: null, degraded: true })).toBe('faded')
  })

  it('正常完成', () => {
    expect(scrollOutcome({ running: false, error: null, degraded: false })).toBe('done')
  })
})
