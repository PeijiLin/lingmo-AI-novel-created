/**
 * 确认弹窗状态机：`await confirm({...})` 返回 Promise<boolean>。
 * 宿主组件渲染 `<ConfirmDialog v-bind="state" ...>` 并调用 settle 收尾。
 */
import { reactive } from 'vue'

export interface ConfirmOptions {
  title: string
  description?: string
  confirmText?: string
  cancelText?: string
  danger?: boolean
}

export interface ConfirmState extends ConfirmOptions {
  open: boolean
  loading: boolean
}

export function useConfirm() {
  const state = reactive<ConfirmState>({
    open: false,
    title: '',
    description: undefined,
    confirmText: '确认',
    cancelText: '取消',
    danger: false,
    loading: false,
  })
  let resolver: ((value: boolean) => void) | null = null

  /** 打开确认弹窗；上一次未决确认按取消收尾，避免悬空 Promise */
  function confirm(options: ConfirmOptions): Promise<boolean> {
    resolver?.(false)
    Object.assign(state, {
      description: undefined,
      confirmText: '确认',
      cancelText: '取消',
      danger: false,
      loading: false,
    }, options)
    state.open = true
    return new Promise<boolean>((resolve) => {
      resolver = resolve
    })
  }

  function settle(value: boolean) {
    state.open = false
    state.loading = false
    const resolve = resolver
    resolver = null
    resolve?.(value)
  }

  return { state, confirm, settle }
}
