/**
 * 整书规划状态管理（M12）：生成 / 轮询 / 编辑 / 确认 / 恢复
 *
 * planId 持久化在 localStorage（后端无规划列表接口），刷新或重进创作台可恢复最近规划；
 * GENERATING 期间 3s 轮询自动推进状态；编辑与确认携带乐观锁版本，冲突向上抛出由调用方提示。
 */
import { onBeforeUnmount, readonly, ref } from 'vue'
import {
  confirmBookPlan,
  createBookPlan,
  editBookPlan,
  getBookPlan,
  refineBookVolume,
  type BookPlanContent,
  type BookPlanIntent,
  type BookPlanVo,
} from '@/api/wholeBook'

const POLL_INTERVAL_MS = 3000

export function planStorageKey(bookId: number): string {
  return `lingmo:book-plan:${bookId}`
}

export function readStoredPlanId(bookId: number): number | null {
  if (typeof localStorage === 'undefined') return null
  const raw = localStorage.getItem(planStorageKey(bookId))
  const id = Number(raw)
  return Number.isFinite(id) && id > 0 ? id : null
}

export function useBookPlan(bookId: number) {
  const plan = ref<BookPlanVo | null>(null)
  const loading = ref(false)
  const submitting = ref(false)
  const savingDraft = ref(false)
  const confirming = ref(false)

  let pollTimer: ReturnType<typeof setTimeout> | null = null
  let pollSeq = 0

  function stopPolling() {
    if (pollTimer !== null) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function apply(next: BookPlanVo) {
    stopPolling()
    plan.value = next
    if (next.status === 'GENERATING') {
      schedulePoll()
    }
  }

  function schedulePoll() {
    const seq = ++pollSeq
    pollTimer = setTimeout(async () => {
      pollTimer = null
      // 序号失效 = 已被新的 apply/generate 取代，本轮轮询作废
      if (seq !== pollSeq || plan.value?.status !== 'GENERATING') return
      try {
        const next = await getBookPlan(bookId, plan.value.id)
        if (seq === pollSeq) apply(next)
      } catch {
        // 单次轮询失败：静默重试（下一次仍由 GENERATING 状态延后调度）
        if (seq === pollSeq && plan.value?.status === 'GENERATING') schedulePoll()
      }
    }, POLL_INTERVAL_MS)
  }

  /** 恢复最近规划（无记录或已失效 → 清理并保持空态） */
  async function restore(): Promise<boolean> {
    const planId = readStoredPlanId(bookId)
    if (!planId) return false
    loading.value = true
    try {
      apply(await getBookPlan(bookId, planId))
      return true
    } catch {
      localStorage.removeItem(planStorageKey(bookId))
      plan.value = null
      return false
    } finally {
      loading.value = false
    }
  }

  /** 发起规划生成（新意图或从确认版派生），成功后开始轮询 */
  async function generate(intent: BookPlanIntent, sourcePlanId?: number | null): Promise<BookPlanVo> {
    submitting.value = true
    try {
      const next = await createBookPlan(bookId, { intent, sourcePlanId })
      localStorage.setItem(planStorageKey(bookId), String(next.id))
      apply(next)
      return next
    } finally {
      submitting.value = false
    }
  }

  /** 保存草稿编辑（乐观锁）；40900 冲突时向上抛出，调用方提示刷新 */
  async function saveEdits(content: BookPlanContent): Promise<BookPlanVo> {
    if (!plan.value) throw new Error('尚未创建规划')
    savingDraft.value = true
    try {
      const next = await editBookPlan(bookId, plan.value.id, plan.value.version, content)
      apply(next)
      return next
    } finally {
      savingDraft.value = false
    }
  }

  /** L1 卷细化：派生生成中修订并进入轮询（完成后自动转 DRAFT） */
  async function refineVolume(volumeKey: string): Promise<BookPlanVo> {
    if (!plan.value) throw new Error('尚未创建规划')
    const next = await refineBookVolume(bookId, plan.value.id, volumeKey)
    localStorage.setItem(planStorageKey(bookId), String(next.id))
    apply(next)
    return next
  }

  /** 确认当前草稿为不可变版本 */
  async function confirm(): Promise<BookPlanVo> {
    if (!plan.value) throw new Error('尚未创建规划')
    confirming.value = true
    try {
      const next = await confirmBookPlan(bookId, plan.value.id, plan.value.version)
      apply(next)
      return next
    } finally {
      confirming.value = false
    }
  }

  onBeforeUnmount(stopPolling)

  return {
    plan,
    loading: readonly(loading),
    submitting: readonly(submitting),
    savingDraft: readonly(savingDraft),
    confirming: readonly(confirming),
    restore,
    generate,
    saveEdits,
    refineVolume,
    confirm,
  }
}
