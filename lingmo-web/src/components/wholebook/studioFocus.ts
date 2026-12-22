/**
 * 整书工作台 · 专注阅读上下文（StudioWorkspace provide，ChapterWorkbench / 浮动坞 inject）。
 * 纯 UI 状态，不进 store，不改数据契约；脱离工作台单独挂载组件时 inject 返回 null。
 */
import { inject, provide, type InjectionKey, type Ref } from 'vue'

export interface StudioFocusContext {
  focusMode: Ref<boolean>
  toggleFocus: () => void
}

const STUDIO_FOCUS_KEY: InjectionKey<StudioFocusContext> = Symbol('studio-focus')

export function provideStudioFocus(ctx: StudioFocusContext): void {
  provide(STUDIO_FOCUS_KEY, ctx)
}

export function injectStudioFocus(): StudioFocusContext | null {
  return inject(STUDIO_FOCUS_KEY, null)
}