/**
 * 可拖拽 + 键盘调整的三栏宽度状态（本地持久化到 localStorage）。
 * 同时供整书工作台（WholeBookStudio）与单章创作工作台复用。
 */
import { getCurrentScope, onScopeDispose, ref, type Ref } from 'vue'

export interface PaneBounds {
  defaultWidth: number
  min: number
  max: number
}

export interface UseResizablePanesOptions {
  storageKey: string
  left: PaneBounds
  right: PaneBounds
}

export interface UseResizablePanesReturn {
  leftWidth: Ref<number>
  rightWidth: Ref<number>
  startDragLeft(event: MouseEvent | PointerEvent): void
  startDragRight(event: MouseEvent | PointerEvent): void
  onKeyResizeLeft(event: KeyboardEvent): void
  onKeyResizeRight(event: KeyboardEvent): void
  resetLeft(): void
  resetRight(): void
}

const KEY_STEP_PX = 16

function clamp(value: number, bounds: PaneBounds): number {
  const numeric = Number.isFinite(value) ? value : bounds.defaultWidth
  return Math.min(bounds.max, Math.max(bounds.min, Math.round(numeric)))
}

function readPersisted(storageKey: string): { left?: number; right?: number } {
  if (typeof localStorage === 'undefined') return {}
  try {
    const raw = localStorage.getItem(storageKey)
    if (!raw) return {}
    const parsed = JSON.parse(raw) as unknown
    if (!parsed || typeof parsed !== 'object') return {}
    const record = parsed as Record<string, unknown>
    return {
      left: typeof record.left === 'number' ? record.left : undefined,
      right: typeof record.right === 'number' ? record.right : undefined,
    }
  } catch {
    return {}
  }
}

function writePersisted(storageKey: string, left: number, right: number): void {
  if (typeof localStorage === 'undefined') return
  try {
    localStorage.setItem(storageKey, JSON.stringify({ left, right }))
  } catch {
    /* 存储不可用时静默降级 */
  }
}

export function useResizablePanes(options: UseResizablePanesOptions): UseResizablePanesReturn {
  const saved = readPersisted(options.storageKey)
  const leftWidth = ref(clamp(saved.left ?? options.left.defaultWidth, options.left))
  const rightWidth = ref(clamp(saved.right ?? options.right.defaultWidth, options.right))

  let cleanupDrag: (() => void) | null = null

  function persist() {
    writePersisted(options.storageKey, leftWidth.value, rightWidth.value)
  }

  function setLeft(next: number) {
    const clamped = clamp(next, options.left)
    if (clamped === leftWidth.value) return
    leftWidth.value = clamped
    persist()
  }

  function setRight(next: number) {
    const clamped = clamp(next, options.right)
    if (clamped === rightWidth.value) return
    rightWidth.value = clamped
    persist()
  }

  function stopDrag() {
    cleanupDrag?.()
    cleanupDrag = null
  }

  function startDrag(event: MouseEvent | PointerEvent, side: 'left' | 'right') {
    stopDrag()
    if (typeof window === 'undefined') return
    event.preventDefault?.()
    const startX = event.clientX
    const startWidth = side === 'left' ? leftWidth.value : rightWidth.value
    const isPointer = event.type === 'pointerdown'
    const moveEvent = isPointer ? 'pointermove' : 'mousemove'
    const endEvent = isPointer ? 'pointerup' : 'mouseup'

    const onMove = (moveEv: Event) => {
      const dx = (moveEv as MouseEvent | PointerEvent).clientX - startX
      if (side === 'left') setLeft(startWidth + dx)
      else setRight(startWidth - dx)
    }
    const onEnd = () => {
      stopDrag()
    }

    window.addEventListener(moveEvent, onMove)
    window.addEventListener(endEvent, onEnd)
    if (isPointer) window.addEventListener('pointercancel', onEnd)
    window.addEventListener('blur', onEnd)
    cleanupDrag = () => {
      window.removeEventListener(moveEvent, onMove)
      window.removeEventListener(endEvent, onEnd)
      if (isPointer) window.removeEventListener('pointercancel', onEnd)
      window.removeEventListener('blur', onEnd)
    }
  }

  function startDragLeft(event: MouseEvent | PointerEvent) {
    startDrag(event, 'left')
  }

  function startDragRight(event: MouseEvent | PointerEvent) {
    startDrag(event, 'right')
  }

  function onKeyResizeLeft(event: KeyboardEvent) {
    if (event.key === 'ArrowRight') {
      event.preventDefault()
      setLeft(leftWidth.value + KEY_STEP_PX)
    } else if (event.key === 'ArrowLeft') {
      event.preventDefault()
      setLeft(leftWidth.value - KEY_STEP_PX)
    }
  }

  function onKeyResizeRight(event: KeyboardEvent) {
    if (event.key === 'ArrowLeft') {
      event.preventDefault()
      setRight(rightWidth.value + KEY_STEP_PX)
    } else if (event.key === 'ArrowRight') {
      event.preventDefault()
      setRight(rightWidth.value - KEY_STEP_PX)
    }
  }

  function resetLeft() {
    setLeft(options.left.defaultWidth)
  }

  function resetRight() {
    setRight(options.right.defaultWidth)
  }

  if (getCurrentScope()) onScopeDispose(stopDrag)

  return {
    leftWidth,
    rightWidth,
    startDragLeft,
    startDragRight,
    onKeyResizeLeft,
    onKeyResizeRight,
    resetLeft,
    resetRight,
  }
}
