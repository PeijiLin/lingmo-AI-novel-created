/**
 * 未保存保护（A1）：切章/离开前的三选确认、路由离开拦截、
 * 关闭标签页提醒与隐藏时抢存。从 CreatorView 抽出，行为不变。
 */
import { onBeforeUnmount, onMounted, reactive, type Ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { useToast } from '@/composables/useToast'

export type UnsavedChoice = 'save' | 'discard' | 'cancel'

interface UseUnsavedGuardOptions {
  dirty: Ref<boolean>
  saving: Ref<boolean>
  persistCurrent: () => Promise<boolean>
}

export function useUnsavedGuard(options: UseUnsavedGuardOptions) {
  const { dirty, saving, persistCurrent } = options
  const toast = useToast()

  const switchPrompt = reactive<{
    open: boolean
    reason: string
    resolve: ((choice: UnsavedChoice) => void) | null
  }>({ open: false, reason: '', resolve: null })

  function askUnsaved(reason: string): Promise<UnsavedChoice> {
    return new Promise((resolve) => {
      switchPrompt.open = true
      switchPrompt.reason = reason
      switchPrompt.resolve = resolve
    })
  }

  function resolveSwitch(choice: UnsavedChoice) {
    const resolve = switchPrompt.resolve
    switchPrompt.open = false
    switchPrompt.resolve = null
    resolve?.(choice)
  }

  onBeforeRouteLeave(async () => {
    if (!dirty.value) return true
    const choice = await askUnsaved('离开创作台')
    if (choice === 'cancel') return false
    if (choice === 'discard') return true
    if (await persistCurrent()) return true
    toast.error('保存失败', '请重试保存，或确认放弃修改后再离开')
    return false
  })

  function onBeforeUnload(event: BeforeUnloadEvent) {
    if (!dirty.value) return
    event.preventDefault()
    event.returnValue = ''
  }

  /** 标签页切走时先抢存一把，降低半途关闭的损失 */
  function onVisibilityChange() {
    if (document.visibilityState === 'hidden' && dirty.value && !saving.value) {
      void persistCurrent()
    }
  }

  onMounted(() => {
    window.addEventListener('beforeunload', onBeforeUnload)
    document.addEventListener('visibilitychange', onVisibilityChange)
  })
  onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', onBeforeUnload)
    document.removeEventListener('visibilitychange', onVisibilityChange)
  })

  return { switchPrompt, askUnsaved, resolveSwitch }
}
