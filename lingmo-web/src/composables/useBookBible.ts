/**
 * 设定集状态管理（P1）：生成 / 轮询 / 编辑 / 确认 / 应用。
 *
 * GENERATING 期间 3s 轮询自动推进；编辑与确认携带乐观锁版本；
 * 应用后本地保留 appliedReport 供面板渲染回执。
 */
import { onBeforeUnmount, readonly, ref } from 'vue'
import {
  applyBookBible,
  confirmBookBible,
  editBookBible,
  generateBookBible,
  getLatestBookBible,
  type BookBibleContent,
  type BookBibleVo,
} from '@/api/wholeBook'

const POLL_INTERVAL_MS = 3000

export function useBookBible(bookId: number) {
  const bible = ref<BookBibleVo | null>(null)
  const loading = ref(false)
  const generating = ref(false)
  const saving = ref(false)
  const confirming = ref(false)
  const applying = ref(false)
  const loadError = ref<string | null>(null)

  let pollTimer: ReturnType<typeof setTimeout> | null = null
  let pollSeq = 0

  function stopPolling() {
    pollSeq += 1
    if (pollTimer !== null) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function apply(next: BookBibleVo | null) {
    bible.value = next
    if (next?.status === 'GENERATING') {
      schedulePoll()
    } else {
      stopPolling()
    }
  }

  function schedulePoll() {
    const seq = ++pollSeq
    stopPolling()
    pollSeq = seq
    pollTimer = setTimeout(async () => {
      if (seq !== pollSeq || !bible.value) return
      try {
        const latest = await getLatestBookBible(bookId)
        if (latest && latest.id === bible.value.id) {
          apply(latest)
        }
      } catch {
        // 单次轮询失败静默重试
        if (seq === pollSeq) {
          pollTimer = setTimeout(schedulePoll, POLL_INTERVAL_MS)
        }
      }
    }, POLL_INTERVAL_MS)
  }

  /** 恢复最新修订（无则空态）；加载失败记录原因供面板展示 InkError。 */
  async function restore(): Promise<boolean> {
    loading.value = true
    loadError.value = null
    try {
      const latest = await getLatestBookBible(bookId)
      apply(latest)
      return !!latest
    } catch (err) {
      bible.value = null
      loadError.value = err instanceof Error ? err.message : '请稍后重试'
      return false
    } finally {
      loading.value = false
    }
  }

  /** AI 生成新修订（异步，GENERATING 轮询）。 */
  async function generate(hint?: string): Promise<BookBibleVo> {
    generating.value = true
    try {
      apply(await generateBookBible(bookId, hint))
      return bible.value!
    } finally {
      generating.value = false
    }
  }

  /** 编辑草稿（乐观锁）。 */
  async function edit(content: BookBibleContent): Promise<BookBibleVo> {
    if (!bible.value) throw new Error('尚未生成设定集')
    saving.value = true
    try {
      const next = await editBookBible(bookId, bible.value.id, bible.value.version, content)
      apply(next)
      return next
    } finally {
      saving.value = false
    }
  }

  /** 确认草稿。 */
  async function confirm(): Promise<BookBibleVo> {
    if (!bible.value) throw new Error('尚未生成设定集')
    confirming.value = true
    try {
      const next = await confirmBookBible(bookId, bible.value.id, bible.value.version)
      apply(next)
      return next
    } finally {
      confirming.value = false
    }
  }

  /** 应用落地（幂等；回执在 appliedReport）。 */
  async function applyBible(): Promise<BookBibleVo> {
    if (!bible.value) throw new Error('尚未生成设定集')
    applying.value = true
    try {
      const next = await applyBookBible(bookId, bible.value.id)
      bible.value = next
      return next
    } finally {
      applying.value = false
    }
  }

  onBeforeUnmount(stopPolling)

  return {
    bible,
    loading: readonly(loading),
    generating: readonly(generating),
    saving: readonly(saving),
    confirming: readonly(confirming),
    applying: readonly(applying),
    loadError: readonly(loadError),
    restore,
    generate,
    edit,
    confirm,
    applyBible,
  }
}
