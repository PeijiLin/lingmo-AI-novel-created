import { describe, expect, it } from 'vitest'
import { agentEventToTrace, reduceAgentEvent, upsertTrace, type TraceEntry } from '../trace'

describe('trace 适配层 · agent 事件归约', () => {
  it('STEP 按 (nodeId, step) 幂等：终态覆盖运行态', () => {
    const trace: TraceEntry[] = []
    reduceAgentEvent(trace, { kind: 'STEP', nodeId: 'CRITIC:1', step: 1, payload: 'RUNNING' })
    reduceAgentEvent(trace, { kind: 'STEP', nodeId: 'CRITIC:1', step: 1, payload: 'DONE' })
    expect(trace).toHaveLength(1)
    expect(trace[0].status).toBe('done')
  })

  it('TOOL_CALL 与 TOOL_RESULT 按 callId 配对成一条', () => {
    const trace: TraceEntry[] = []
    reduceAgentEvent(trace, {
      kind: 'TOOL_CALL',
      nodeId: 'WRITER:1',
      step: 3,
      tool: 'wiki.get',
      payload: { callId: 'c1', args: '{}' },
    })
    reduceAgentEvent(trace, {
      kind: 'TOOL_RESULT',
      nodeId: 'WRITER:1',
      step: 3,
      tool: 'wiki.get',
      ok: true,
      receiptId: 9,
      payload: { callId: 'c1' },
    })
    expect(trace).toHaveLength(1)
    expect(trace[0]).toMatchObject({ kind: 'TOOL', status: 'done', tool: 'wiki.get' })
  })

  it('工具失败保留失败原因且状态为 failed', () => {
    const entry = agentEventToTrace({
      kind: 'TOOL_RESULT',
      nodeId: 'n',
      step: 2,
      tool: 'wiki.get',
      ok: false,
      payload: { callId: 'c2', error: '工具执行失败：超时' },
    })
    expect(entry?.status).toBe('failed')
    expect(entry?.detail).toContain('超时')
  })

  it('FINISH_REPORT 失败带契约原因；CITATION_CHECK 失败不静默', () => {
    expect(
      agentEventToTrace({ kind: 'FINISH_REPORT', nodeId: 'n', step: 4, payload: { ok: false, violations: '缺 deliverable' } }),
    ).toMatchObject({ status: 'failed', detail: '缺 deliverable' })
    expect(agentEventToTrace({ kind: 'CITATION_CHECK', nodeId: 'n', step: 5, ok: false, payload: {} })).toMatchObject({
      kind: 'CANON',
      status: 'failed',
    })
    expect(
      agentEventToTrace({
        kind: 'CITATION_CHECK',
        nodeId: 'n',
        step: 5,
        ok: false,
        payload: { total: 2, cited: [12, 99], invalid: [99] },
      })?.detail,
    ).toContain('99')
  })

  it('预算耗尽与人工卡点也有可读原因', () => {
    expect(
      agentEventToTrace({ kind: 'STEP', nodeId: 'n', step: 6, payload: 'BUDGET:steps-exhausted:8/8' }),
    ).toMatchObject({ status: 'failed', detail: '预算耗尽：steps-exhausted:8/8' })
    expect(agentEventToTrace({ kind: 'ASK_HUMAN', nodeId: 'n', step: 7, payload: { question: '门锁怎么改？' } })).toMatchObject({
      kind: 'DECISION',
      detail: '门锁怎么改？',
    })
  })

  it('未知 kind 返回 null，不产生空行', () => {
    expect(agentEventToTrace({ kind: 'FUTURE_KIND', nodeId: 'n', step: 1 })).toBeNull()
  })

  it('upsert 不重复且 detail 有值才覆盖', () => {
    const trace: TraceEntry[] = []
    upsertTrace(trace, { key: 'k', kind: 'STEP', status: 'running', detail: '开始' })
    upsertTrace(trace, { key: 'k', kind: 'STEP', status: 'done' })
    expect(trace).toEqual([{ key: 'k', kind: 'STEP', status: 'done', detail: '开始' }])
  })
})
