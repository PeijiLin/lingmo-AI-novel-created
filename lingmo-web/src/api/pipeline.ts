/**
 * AI 创作流水线（/api/book/create/ai/*，多智能体四档管道）
 *
 * 路径说明：后端 context-path=/api 且控制器自带 /api 前缀，
 * 真实路径为 /api/api/book/create/ai/*（baseUrl '/api' + 下列 path）。
 *
 * 同步模式：SSE 混合事件流（stage/content），见 utils/sse.ts
 * 异步模式：提交返回 taskId → 轮询任务进度（usage/degraded/error）
 * 旧五端点（polish/create/continue/dialogue/activate）保留兼容。
 */
import { http } from '@/utils/http'
import { streamSse, type SseEvent } from '@/utils/sse'
import type { AiChatRequest, ChapterOutline, CreationTask, RunSummary } from './types'

const BASE = '/api/book/create/ai'

/** 同步运行流水线（SSE：stage 进度 + content 流式正文） */
export function runPipeline(
  request: AiChatRequest,
  onEvent: (event: SseEvent) => void,
  options?: { signal?: AbortSignal; idleTimeoutMs?: number },
): Promise<void> {
  return streamSse(`${BASE}/pipeline`, {
    body: request,
    onEvent,
    signal: options?.signal,
    idleTimeoutMs: options?.idleTimeoutMs,
  })
}

/** 提交异步创作任务（整章/批量），返回 taskId */
export function submitAsyncPipeline(request: AiChatRequest): Promise<number> {
  return http.post<number>(`${BASE}/pipeline/async`, request)
}

/** 查询异步任务进度与用量（轮询） */
export function queryCreationTask(taskId: number): Promise<CreationTask> {
  return http.get<CreationTask>(`${BASE}/pipeline/task/${taskId}`)
}

/**
 * 请求取消任务（协作式）：PENDING 直接落终态 CANCELLED；RUNNING 在下一个阶段边界
 * （规划/首写/评审/重写/润色之前）中止并保留已产生的阶段产物。返回 false 表示任务已终态。
 */
export function cancelPipelineTask(taskId: number): Promise<boolean> {
  return http.post<boolean>(`${BASE}/pipeline/task/${taskId}/cancel`, {})
}

/** 查询 run 级执行汇总：任务 + 成功节点 + 阶段产物概览（不含正文） */
/** 预览生成的章名/简介：读 PLANNING round 1 产物；404 时由调用方降级 */
export function queryTaskOutline(taskId: number): Promise<ChapterOutline> {
  return http.get<ChapterOutline>(`${BASE}/pipeline/task/${taskId}/outline`)
}

/** 异步整章任务终稿正文：供前端生成可采纳朱批，此前只能在 artifact 表里看到。 */
export function queryFinalDraft(taskId: number): Promise<{ text: string; stage?: string; round?: number }> {
  return http.get(`${BASE}/pipeline/task/${taskId}/draft`)
}

export function queryRun(runId: number): Promise<RunSummary> {
  return http.get<RunSummary>(`${BASE}/pipeline/run/${runId}`)
}

/** PRECISE 双稿对比：甲乙稿正文、token 用量与择优结果 */
export function queryDrafts(runId: number): Promise<{
  drafts: Array<{ variant?: number; text?: string; tokens?: number; rejected?: boolean }>
  winner?: string | null
}> {
  return http.get(`${BASE}/pipeline/run/${runId}/drafts`)
}

/* ---------------- 旧五端点（非流式，兼容保留） ---------------- */

export function polishContent(request: AiChatRequest): Promise<string[]> {
  return http.post<string[]>(`${BASE}/polish`, request)
}

export function generateDialogue(request: AiChatRequest): Promise<string[]> {
  return http.post<string[]>(`${BASE}/dialogue`, request)
}

export function createContent(request: AiChatRequest): Promise<string[]> {
  return http.post<string[]>(`${BASE}/create`, request)
}

export function continueWriting(request: AiChatRequest): Promise<string[]> {
  return http.post<string[]>(`${BASE}/continue`, request)
}

export function activateInspiration(request: AiChatRequest): Promise<string[]> {
  return http.post<string[]>(`${BASE}/activate`, request)
}
