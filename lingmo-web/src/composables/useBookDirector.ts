/**
 * A6 导演工作区状态：定位当前整书任务 → 加载决策/作者卡点/规划提案 → 答复与裁定 → 章卡版本。
 *
 * 轮询：任务未结束（非 READY/CANCELLED）或存在待处理卡点时每 3 秒刷新；
 * 操作成功后立即刷新一次。答复/裁定携带期望版本，冲突由调用方提示刷新。
 */
import { computed, onBeforeUnmount, readonly, ref } from 'vue'
import {
  getBookRun,
  listAuthorRequests,
  listBookRuns,
  listDirectorDecisions,
  listExecutionCards,
  listPlanProposals,
  respondAuthorRequest,
  resolvePlanProposal,
  type AuthorRequest,
  type BookRunDetail,
  type DirectorDecision,
  type ExecutionCard,
  type PlanProposal,
} from '@/api/wholeBook'

const POLL_INTERVAL_MS = 3000
const SETTLED_STATUSES = new Set(['READY', 'CANCELLED'])

export function useBookDirector(bookId: number) {
  const run = ref<BookRunDetail | null>(null)
  const decisions = ref<DirectorDecision[]>([])
  const requests = ref<AuthorRequest[]>([])
  const proposals = ref<PlanProposal[]>([])
  const loading = ref(false)
  const busy = ref(false)
  const cards = ref<ExecutionCard[]>([])
  const cardsChapterKey = ref<string | null>(null)

  let pollTimer: ReturnType<typeof setTimeout> | null = null
  let pollSeq = 0

  const pendingRequest = computed<AuthorRequest | null>(() =>
    run.value?.pending?.authorRequest ?? requests.value.find((request) => request.status === 'PENDING') ?? null,
  )
  const pendingProposal = computed<PlanProposal | null>(() =>
    run.value?.pending?.planProposal ?? proposals.value.find((proposal) => proposal.status === 'PENDING') ?? null,
  )

  function stopPolling() {
    if (pollTimer !== null) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function shouldPoll(): boolean {
    return !!run.value && (!SETTLED_STATUSES.has(run.value.run.status)
      || !!pendingRequest.value || !!pendingProposal.value)
  }

  function schedulePoll() {
    if (!shouldPoll()) return
    const seq = ++pollSeq
    pollTimer = setTimeout(async () => {
      pollTimer = null
      if (seq !== pollSeq) return
      try {
        await load(run.value?.run.id)
      } catch {
        schedulePoll()
      }
    }, POLL_INTERVAL_MS)
  }

  function apply() {
    stopPolling()
    schedulePoll()
  }

  /** 恢复最近任务（优先非取消），并并行加载导演账本；无任务返回 false */
  async function load(runId?: number): Promise<boolean> {
    loading.value = true
    try {
      const summaries = await listBookRuns(bookId, 10)
      const target = runId != null
        ? summaries.find((summary) => summary.id === runId)
        : summaries.find((summary) => summary.status !== 'CANCELLED') ?? summaries[0]
      if (!target) {
        run.value = null
        decisions.value = []
        requests.value = []
        proposals.value = []
        return false
      }
      const [detail, decisionRows, requestRows, proposalRows] = await Promise.all([
        getBookRun(bookId, target.id),
        listDirectorDecisions(bookId, target.id),
        listAuthorRequests(bookId, target.id),
        listPlanProposals(bookId, target.id),
      ])
      run.value = detail
      decisions.value = decisionRows
      requests.value = requestRows
      proposals.value = proposalRows
      return true
    } finally {
      loading.value = false
      apply()
    }
  }

  async function refresh(): Promise<void> {
    await load(run.value?.run.id)
  }

  async function respond(replyType: 'ANSWER' | 'APPROVE' | 'REJECT', text?: string): Promise<void> {
    const request = pendingRequest.value
    if (!request || !run.value) return
    busy.value = true
    try {
      await respondAuthorRequest(bookId, run.value.run.id, request.requestId, {
        expectedVersion: request.version,
        replyType,
        text: text ?? null,
        candidateId: request.candidateId ?? null,
      })
      await refresh()
    } finally {
      busy.value = false
    }
  }

  async function resolve(accept: boolean, note?: string): Promise<void> {
    const proposal = pendingProposal.value
    if (!proposal || !run.value) return
    busy.value = true
    try {
      await resolvePlanProposal(bookId, run.value.run.id, proposal.proposalId, {
        expectedVersion: proposal.version,
        accept,
        note: note ?? null,
      })
      await refresh()
    } finally {
      busy.value = false
    }
  }

  async function loadCards(chapterKey: string): Promise<void> {
    if (!run.value) return
    cardsChapterKey.value = chapterKey
    cards.value = await listExecutionCards(bookId, run.value.run.id, chapterKey)
  }

  onBeforeUnmount(stopPolling)

  return {
    run,
    decisions,
    requests,
    proposals,
    pendingRequest,
    pendingProposal,
    loading: readonly(loading),
    busy: readonly(busy),
    cards,
    cardsChapterKey,
    load,
    refresh,
    respond,
    resolve,
    loadCards,
  }
}
