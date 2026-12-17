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
  extendBookPlan,
  getBookPlan,
  listBookPlans,
  refineBookVolume,
  type BookPlanContent,
  type BookPlanIntent,
  type BookPlanSummary,
  type BookPlanVo,
} from '@/api/wholeBook'
import { scopedGetItem, scopedSetItem, scopedRemoveItem } from '@/utils/localScope'

const POLL_INTERVAL_MS = 3000

export function planStorageKey(bookId: number): string {
  return `lingmo:book-plan:${bookId}`
}

function readPlanStorage(bookId: number): string | null {
  return typeof localStorage === 'undefined' ? null : scopedGetItem(planStorageKey(bookId))
}

export function writeStoredPlanId(bookId: number, planId: number): void {
  if (typeof localStorage === 'undefined') return
  scopedSetItem(planStorageKey(bookId), String(planId))
}

export function clearStoredPlanId(bookId: number): void {
  if (typeof localStorage === 'undefined') return
  scopedRemoveItem(planStorageKey(bookId))
}

export function readStoredPlanId(bookId: number): number | null {
  const raw = readPlanStorage(bookId)
  const id = Number(raw)
  return Number.isFinite(id) && id > 0 ? id : null
}

export function useBookPlan(bookId: number) {
  const plan = ref<BookPlanVo | null>(null)
  const loading = ref(false)
  const submitting = ref(false)
  const savingDraft = ref(false)
  const confirming = ref(false)
  const extending = ref(false)
  const summaries = ref<BookPlanSummary[]>([])
  const listLoading = ref(false)
  const loadError = ref<string | null>(null)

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

  /** 恢复最近规划（localStorage 失效时回退服务端列表；无记录保持空态） */
  async function restore(): Promise<boolean> {
    loading.value = true
    loadError.value = null
    try {
      const planId = readStoredPlanId(bookId)
      if (planId) {
        try {
          apply(await getBookPlan(bookId, planId))
          return true
        } catch {
          clearStoredPlanId(bookId)
          plan.value = null
        }
      }
      const summaries = await listBookPlans(bookId, 20)
      const target = summaries.find((item) => item.status === 'CONFIRMED')
        ?? summaries.find((item) => item.status === 'DRAFT' || item.status === 'GENERATING')
      if (!target) return false
      writeStoredPlanId(bookId, target.id)
      apply(await getBookPlan(bookId, target.id))
      return true
    } catch (err) {
      clearStoredPlanId(bookId)
      plan.value = null
      loadError.value = err instanceof Error ? err.message : '请稍后重试'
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
      writeStoredPlanId(bookId, next.id)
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
    writeStoredPlanId(bookId, next.id)
    apply(next)
    return next
  }

  /** 扩展规划：保留旧章卡，只生成新增章段（完成后转 DRAFT） */
  async function extend(additionalChapters: number, targetChapterWords: number): Promise<BookPlanVo> {
    if (!plan.value) throw new Error('尚未创建规划')
    extending.value = true
    try {
      const next = await extendBookPlan(bookId, plan.value.id, {
        expectedVersion: plan.value.version,
        additionalChapters,
        targetChapterWords,
      })
      writeStoredPlanId(bookId, next.id)
      apply(next)
      return next
    } finally {
      extending.value = false
    }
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

  /** 版本历史：按服务端列表加载 */
  async function loadPlans(limit = 20): Promise<BookPlanSummary[]> {
    listLoading.value = true
    try {
      summaries.value = await listBookPlans(bookId, limit)
      return summaries.value
    } finally {
      listLoading.value = false
    }
  }

  /** 切到指定规划版本（DRAFT 可编辑 / CONFIRMED 只读 / GENERATING 轮询） */
  async function switchPlan(planId: number): Promise<BookPlanVo> {
    if (plan.value?.id === planId) return plan.value
    loading.value = true
    try {
      const next = await getBookPlan(bookId, planId)
      writeStoredPlanId(bookId, next.id)
      apply(next)
      return next
    } finally {
      loading.value = false
    }
  }

  onBeforeUnmount(stopPolling)

  return {
    plan,
    loading: readonly(loading),
    submitting: readonly(submitting),
    savingDraft: readonly(savingDraft),
    confirming: readonly(confirming),
    extending: readonly(extending),
    summaries,
    listLoading: readonly(listLoading),
    loadError: readonly(loadError),
    restore,
    generate,
    saveEdits,
    refineVolume,
    extend,
    loadPlans,
    switchPlan,
    confirm,
  }
}
