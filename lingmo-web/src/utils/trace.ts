/**
 * agent 事件 → 统一轨迹视图模型（TraceEntry）。
 *
 * 后端单一 agent 通道 + kind 判别（ProgressEmitter.emitAgent）；本适配层是纯函数，
 * 幂等键保证重连/回锋重复事件不产生重复行：
 * - STEP 按 (nodeId, step) 合并，终态覆盖运行态；
 * - TOOL_CALL / TOOL_RESULT 按 payload.callId 配对（无 callId 的老后端退化为工具名）；
 * - FINISH_REPORT / CITATION_CHECK / ASK_HUMAN / HYPOTHESIS 各成一条。
 */
import type { AgentEventPayload } from '@/utils/sse'

export type TraceKind = 'STEP' | 'TOOL' | 'DECISION' | 'SETTLEMENT' | 'CANON' | 'STAGE'
export type TraceStatus = 'running' | 'done' | 'failed' | 'info'

export interface TraceEntry {
  /** 幂等键 */
  key: string
  /** 时间（持久化来源有；实时来源为本地到达时刻） */
  at?: string
  kind: TraceKind
  status: TraceStatus
  nodeId?: string
  step?: number
  tool?: string
  /** 回执摘要 / 决策原文 / 失败原因 */
  detail?: string
  chapterOrdinal?: number
  /** CITATION_CHECK 未通过的 wiki 页 id（供落稿时 CiteMark 标失败态） */
  invalidCiteIds?: string[]
}

function payloadOf(event: AgentEventPayload): Record<string, unknown> {
  const payload = event.payload
  return payload && typeof payload === 'object' ? (payload as Record<string, unknown>) : {}
}

function asString(value: unknown): string | undefined {
  return typeof value === 'string' && value.length > 0 ? value : undefined
}

function stepStatus(raw: string): TraceStatus {
  if (raw === 'RUNNING') return 'running'
  if (raw === 'FAILED' || raw.startsWith('BUDGET')) return 'failed'
  return 'done'
}

/** 单条 agent 事件 → 轨迹条目；未知 kind 返回 null（向后兼容老/新后端） */
export function agentEventToTrace(event: AgentEventPayload): TraceEntry | null {
  const node = event.nodeId ?? ''
  const step = event.step ?? 0
  const payload = payloadOf(event)

  switch (event.kind) {
    case 'STEP': {
      const raw = typeof event.payload === 'string' ? event.payload : asString(payload.status) ?? 'RUNNING'
      const status = stepStatus(raw)
      return {
        key: `STEP:${node}:${step}`,
        kind: 'STEP',
        status,
        nodeId: node,
        step,
        detail:
          raw.startsWith('BUDGET')
            ? `预算耗尽：${raw.slice('BUDGET:'.length)}`
            : status === 'failed'
              ? '本步失败'
              : undefined,
      }
    }
    case 'TOOL_CALL': {
      const callId = asString(payload.callId) ?? event.tool ?? 'call'
      return {
        key: `TOOL:${node}:${step}:${callId}`,
        kind: 'TOOL',
        status: 'running',
        nodeId: node,
        step,
        tool: event.tool ?? undefined,
        detail: `调用 ${event.tool ?? '工具'}`,
      }
    }
    case 'TOOL_RESULT': {
      const callId = asString(payload.callId) ?? event.tool ?? 'call'
      const failed = event.ok === false
      return {
        key: `TOOL:${node}:${step}:${callId}`,
        kind: 'TOOL',
        status: failed ? 'failed' : 'done',
        nodeId: node,
        step,
        tool: event.tool ?? undefined,
        detail: asString(payload.error) ?? (failed ? '执行失败' : `回执 ${event.receiptId ?? '已落盘'}`),
      }
    }
    case 'FINISH_REPORT': {
      const ok = payload.ok !== false
      return {
        key: `FINISH:${node}:${step}`,
        kind: 'STEP',
        status: ok ? 'done' : 'failed',
        nodeId: node,
        step,
        detail: ok ? '收口完成' : asString(payload.violations) ?? '收口校验未通过',
      }
    }
    case 'HYPOTHESIS': {
      return {
        key: `HYP:${node}:${step}`,
        kind: 'DECISION',
        status: 'info',
        nodeId: node,
        step,
        detail: asString(payload.text) ?? asString(payload.reason) ?? '质疑假设',
      }
    }
    case 'CITATION_CHECK': {
      const failed = event.ok === false
      const invalid = Array.isArray(payload.invalid)
        ? payload.invalid.map((id) => String(id)).filter(Boolean)
        : []
      return {
        key: `CITE:${node}:${step}`,
        kind: 'CANON',
        status: failed ? 'failed' : 'done',
        nodeId: node,
        step,
        tool: event.tool ?? undefined,
        detail: failed
          ? invalid.length
            ? `引文校验未通过：无上下文来源的引用 ${invalid.join('、')}`
            : '引文校验未通过'
          : '引文校验通过',
        invalidCiteIds: invalid.length ? invalid : undefined,
      }
    }
    case 'ASK_HUMAN': {
      return {
        key: `ASK:${node}:${step}`,
        kind: 'DECISION',
        status: 'info',
        nodeId: node,
        step,
        detail: asString(payload.question) ?? '等待人工决定',
      }
    }
    default:
      return null
  }
}

/** 就地 upsert：同键合并（终态覆盖运行态，detail 有值才覆盖） */
export function upsertTrace(trace: TraceEntry[], entry: TraceEntry): void {
  const index = trace.findIndex((item) => item.key === entry.key)
  if (index < 0) {
    trace.push(entry)
    return
  }
  const previous = trace[index]
  trace[index] = {
    ...previous,
    ...entry,
    status: previous.status === 'running' && entry.status === 'running' ? 'running' : entry.status,
    detail: entry.detail ?? previous.detail,
  }
}

/** 归约一条 agent 事件（幂等；state.trace 就地更新） */
export function reduceAgentEvent(trace: TraceEntry[], event: AgentEventPayload): void {
  const entry = agentEventToTrace(event)
  if (entry) upsertTrace(trace, entry)
}

/** 整书持久化活动 → 同一 TraceEntry（kind 直接映射；at 用服务端时间） */
export function activityEventToTrace(event: {
  id: string
  at?: string | null
  kind: string
  chapterOrdinal?: number | null
  label: string
  detail?: string | null
}): TraceEntry {
  const kind: TraceKind =
    event.kind === 'TOOL'
      ? 'TOOL'
      : event.kind === 'DECISION'
        ? 'DECISION'
        : event.kind === 'SETTLEMENT'
          ? 'SETTLEMENT'
          : event.kind === 'CANON'
            ? 'CANON'
            : 'STAGE'
  return {
    key: `ACT:${event.id}`,
    at: event.at ?? undefined,
    kind,
    status: 'info',
    detail: event.detail ?? undefined,
    chapterOrdinal: event.chapterOrdinal ?? undefined,
  }
}
