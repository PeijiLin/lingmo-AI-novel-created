/**
 * 整书工作台 · 驾驶舱 / 阅读工作台模式与全局抽屉联动上下文（WholeBookStudio provide，子视图 inject）。
 * 纯 UI 壳层状态，不进 store，不改数据契约；脱离工作台单独挂载组件时 inject 返回 null。
 */
import { inject, provide, type InjectionKey, type Ref } from 'vue'

export type StudioWorkspaceMode = 'cockpit' | 'reader'

export interface StudioShellContext {
  workspaceMode: Ref<StudioWorkspaceMode>
  openCockpit: () => void
  openReader: () => void
  openBible: () => void
  openDirector: () => void
  todoOpenTick: Ref<number>
  requestTodoOpen: () => void
}

const STUDIO_SHELL_KEY: InjectionKey<StudioShellContext> = Symbol('studio-shell')

export function provideStudioShell(ctx: StudioShellContext): StudioShellContext {
  provide(STUDIO_SHELL_KEY, ctx)
  return ctx
}

export function injectStudioShell(): StudioShellContext | null {
  return inject(STUDIO_SHELL_KEY, null)
}
