/**
 * run 级对话时间线（HITL 决策卡 + 作者消息）：
 * 3 秒轮询只读拉取（GET dialogue），发送消息携带 clientMessageId 幂等；
 * 轮询/刷新失败保留上次成功数据并暴露 error，由面板展示内联错误条。
 */
import { computed, getCurrentScope, onScopeDispose, ref, watch, type Ref } from 'vue'
import {
  getRunDialogue,
  postDialogueMessage,
  type AuthorRequest,
  type DialogueItem,
  type PlanProposal,
} from '@/api/wholeBook'

const POLL_INTERVAL_MS = 3000

function newClientMessageId(): string {
  const cryptoObj = (globalThis as { crypto?: { randomUUID?: () => string } }).crypto
  if (cryptoObj && typeof cryptoObj.randomUUID === 'function') return cryptoObj.randomUUID()
  return `msg-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

export interface UseRunDialogueOptions {
  /** 是否继续轮询（默认 true）；任务已结束、SSE 已连接或页面隐藏时可返回 false */
  shouldPoll?: () => boolean
  /** 外部刷新信号（如 SSE todo 事件递增 tick）：变化时立即拉取一次 */
  refreshSignal?: Ref<number>
}

export function useRunDialogue(
  bookId: number,
  getRunId: () => number | null | undefined,
  options: UseRunDialogueOptions = {},
) {
  const shouldPoll = options.shouldPoll ?? (() => true)

  const items = ref<DialogueItem[]>([])
  const pendingRequest = ref<AuthorRequest | null>(null)
  const pendingProposal = ref<PlanProposal | null>(null)
  const loaded = ref(false)
  const loading = ref(false)
  const error = ref<string | null>(null)
  const sending = ref(false)

  let timer: ReturnType<typeof setInterval> | null = null
  let loadSeq = 0
  let pendingSend: { content: string; clientMessageId: string } | null = null

  const canCompose = computed(() => !!pendingRequest.value || !!pendingProposal.value)

  function stopPolling() {
    if (timer !== null) {
      clearInterval(timer)
      timer = null
    }
  }

  function startPolling() {
    if (timer !== null) return
    timer = setInterval(() => {
      if (!getRunId()) {
        stopPolling()
        return
      }
      if (!shouldPoll()) return
      void load()
    }, POLL_INTERVAL_MS)
  }

  async function load(): Promise<void> {
    const runId = getRunId()
    if (!runId) return
    const seq = ++loadSeq
    loading.value = true
    try {
      const data = await getRunDialogue(bookId, runId)
      if (seq !== loadSeq || getRunId() !== runId) return
      items.value = data?.items ?? []
      pendingRequest.value = data?.pendingRequest ?? null
      pendingProposal.value = data?.pendingProposal ?? null
      loaded.value = true
      error.value = null
    } catch (err) {
      if (seq !== loadSeq) return
      const message = err instanceof Error ? err.message : '请求失败'
      error.value = `${message}，已保留上次数据`
    } finally {
      if (seq === loadSeq) loading.value = false
    }
  }

  async function refresh(): Promise<void> {
    await load()
  }

  /** 发送消息：同一内容失败重试复用 clientMessageId；空白不发，返回 false */
  async function sendMessage(raw: string): Promise<boolean> {
    const runId = getRunId()
    const content = (raw ?? '').trim()
    if (!runId || !content || sending.value) return false
    sending.value = true
    const clientMessageId =
      pendingSend && pendingSend.content === content ? pendingSend.clientMessageId : newClientMessageId()
    pendingSend = { content, clientMessageId }
    try {
      await postDialogueMessage(bookId, runId, { content, clientMessageId })
      pendingSend = null
      await load()
      return true
    } finally {
      sending.value = false
    }
  }

  watch(
    () => getRunId(),
    (runId) => {
      stopPolling()
      loadSeq++
      pendingSend = null
      items.value = []
      pendingRequest.value = null
      pendingProposal.value = null
      loaded.value = false
      loading.value = false
      error.value = null
      if (!runId) return
      startPolling()
      void load()
    },
    { immediate: true },
  )

  if (options.refreshSignal) {
    watch(options.refreshSignal, () => {
      if (getRunId()) void load()
    })
  }

  if (getCurrentScope()) onScopeDispose(stopPolling)

  return {
    items,
    pendingRequest,
    pendingProposal,
    loaded,
    loading,
    error,
    sending,
    canCompose,
    sendMessage,
    refresh,
  }
}
