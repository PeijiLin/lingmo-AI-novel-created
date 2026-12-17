/**
 * 整书任务卡点答复与任务生命周期（从 WholeBookRunPanel 抽出）：
 * 待处理作者请求/规划提案、取消二次确认、已取消任务重启与章末模式切换。
 */
import { computed, ref, type ComputedRef } from 'vue'
import {
  respondAuthorRequest,
  resolvePlanProposal,
  type AuthorRequest,
  type BookExecutionMode,
  type BookRunDetail,
  type CreationMode,
  type PlanProposal,
} from '@/api/wholeBook'
import type { useBookRun } from './useBookRun'

type BookRunStore = ReturnType<typeof useBookRun>

interface UseRunLifecycleOptions {
  bookId: number
  detail: ComputedRef<BookRunDetail | null>
  getConfirmedPlanId: () => number | null | undefined
  getConfirmedPlanVersion: () => number | null | undefined
  create: BookRunStore['create']
  cancel: BookRunStore['cancel']
  restore: BookRunStore['restore']
  onError: (err: unknown) => void
}

export function useRunLifecycle(options: UseRunLifecycleOptions) {
  const { bookId, detail, getConfirmedPlanId, getConfirmedPlanVersion, create, cancel, restore, onError } = options

  /* ---------------- 待处理卡点（就地答复/裁定，携带期望版本） ---------------- */

  const pendingRequest = computed<AuthorRequest | null>(() => detail.value?.pending?.authorRequest ?? null)
  const pendingProposal = computed<PlanProposal | null>(() => detail.value?.pending?.planProposal ?? null)
  const pendingBusy = ref(false)

  async function answerPending(text: string): Promise<boolean> {
    const current = detail.value
    const request = pendingRequest.value
    if (!current || !request) return false
    pendingBusy.value = true
    try {
      await respondAuthorRequest(bookId, current.run.id, request.requestId, {
        expectedVersion: request.version,
        replyType: 'ANSWER',
        text,
        candidateId: request.candidateId ?? null,
      })
      await restore()
      return true
    } catch (err) {
      onError(err)
      return false
    } finally {
      pendingBusy.value = false
    }
  }

  async function decidePending(replyType: 'APPROVE' | 'REJECT'): Promise<boolean> {
    const current = detail.value
    const request = pendingRequest.value
    if (!current || !request) return false
    pendingBusy.value = true
    try {
      await respondAuthorRequest(bookId, current.run.id, request.requestId, {
        expectedVersion: request.version,
        replyType,
        text: null,
        candidateId: request.candidateId ?? null,
      })
      await restore()
      return true
    } catch (err) {
      onError(err)
      return false
    } finally {
      pendingBusy.value = false
    }
  }

  async function resolvePendingProposal(accept: boolean): Promise<boolean> {
    const current = detail.value
    const proposal = pendingProposal.value
    if (!current || !proposal) return false
    pendingBusy.value = true
    try {
      await resolvePlanProposal(bookId, current.run.id, proposal.proposalId, {
        expectedVersion: proposal.version,
        accept,
        note: null,
      })
      await restore()
      return true
    } catch (err) {
      onError(err)
      return false
    } finally {
      pendingBusy.value = false
    }
  }

  /* ---------------- 取消确认 + 已取消任务重启 ---------------- */

  /** 取消是终结态：先二次确认，避免误点把未交付章节一次性作废 */
  const cancelConfirmOpen = ref(false)

  function openCancelConfirm() {
    cancelConfirmOpen.value = true
  }

  function dismissCancelConfirm() {
    cancelConfirmOpen.value = false
  }

  async function confirmCancel() {
    try {
      await cancel()
      cancelConfirmOpen.value = false
    } catch (err) {
      onError(err)
    }
  }

  const isCancelled = computed(() => detail.value?.run.status === 'CANCELLED')

  /** 重启默认走工作流（不经过导演回合），可手动切回自主导演；质量档沿用原任务 */
  const restartMode = ref<BookExecutionMode>('WORKFLOW')

  /** 已取消任务不可恢复；在当前确认规划上重新启动，执行模式由作者选择，质量档沿用原任务 */
  async function handleRestart() {
    if (!getConfirmedPlanId()) return
    const policy = detail.value?.run.policy
    try {
      await create(getConfirmedPlanId()!, {
        planVersion: getConfirmedPlanVersion() ?? undefined,
        trialEnabled: true,
        executionMode: restartMode.value,
        mode: (policy?.mode as CreationMode | undefined) ?? 'STANDARD',
      })
    } catch (err) {
      onError(err)
    }
  }

  /* ---------------- A6 章末模式切换 ---------------- */

  /** 来源任务须已结束（READY/PAUSED）且未派生后继；后端按已采用正文前缀重算起点 */
  const switchOpen = ref(false)
  const switchMode = ref<BookExecutionMode>('AUTONOMOUS')
  const canSwitchRun = computed(() => {
    const current = detail.value?.run
    return !!current && (current.status === 'READY' || current.status === 'PAUSED') && !current.successorRunId
  })

  function openSwitchRun() {
    const currentMode = detail.value?.run.policy?.executionMode as BookExecutionMode | undefined
    switchMode.value = currentMode === 'AUTONOMOUS' ? 'WORKFLOW' : 'AUTONOMOUS'
    switchOpen.value = true
  }

  async function confirmSwitchRun() {
    const current = detail.value?.run
    if (!current) return
    try {
      await create(current.planId, {
        planVersion: current.planVersion,
        executionMode: switchMode.value,
        // 沿用来源任务的推理模式档位：只切换执行模式，不重置为 STANDARD
        mode: (current.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
        trialEnabled: false,
        // 确定性幂等键：双击/重试不重复派生后继任务
        idempotencyKey: `mode-switch-${current.id}-${switchMode.value}`,
        sourceRunId: current.id,
        expectedSourceVersion: current.version,
      })
      switchOpen.value = false
    } catch (err) {
      onError(err)
    }
  }

  return {
    pendingRequest,
    pendingProposal,
    pendingBusy,
    answerPending,
    decidePending,
    resolvePendingProposal,
    cancelConfirmOpen,
    openCancelConfirm,
    dismissCancelConfirm,
    confirmCancel,
    isCancelled,
    restartMode,
    handleRestart,
    switchOpen,
    switchMode,
    canSwitchRun,
    openSwitchRun,
    confirmSwitchRun,
  }
}
