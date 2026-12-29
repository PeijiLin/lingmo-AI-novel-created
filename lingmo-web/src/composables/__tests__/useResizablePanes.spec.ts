import { effectScope } from 'vue'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useResizablePanes } from '../useResizablePanes'

const STORAGE_KEY = 'lingmo:test-panes'

const DEFAULT_OPTS = {
  storageKey: STORAGE_KEY,
  left: { defaultWidth: 260, min: 180, max: 420 },
  right: { defaultWidth: 340, min: 240, max: 520 },
}

describe('useResizablePanes · 拖拽与键盘分栏', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  afterEach(() => {
    localStorage.clear()
  })

  it('无缓存时使用默认宽度', () => {
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!
    expect(panes.leftWidth.value).toBe(260)
    expect(panes.rightWidth.value).toBe(340)
    scope.stop()
  })

  it('从 localStorage 恢复并钳制在 [min, max] 范围内', () => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ left: 999, right: 100 }))
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!
    expect(panes.leftWidth.value).toBe(420)
    expect(panes.rightWidth.value).toBe(240)
    scope.stop()
  })

  it('localStorage 内容损坏时回落默认宽度', () => {
    localStorage.setItem(STORAGE_KEY, '{broken-json')
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!
    expect(panes.leftWidth.value).toBe(260)
    expect(panes.rightWidth.value).toBe(340)
    scope.stop()
  })

  it('拖拽左右分栏并钳制边界、持久化到 localStorage', () => {
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!

    panes.startDragLeft(new MouseEvent('mousedown', { clientX: 260 }))
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: 310 }))
    window.dispatchEvent(new MouseEvent('mouseup', { clientX: 310 }))
    expect(panes.leftWidth.value).toBe(310)

    // 超出上限被钳制在 max
    panes.startDragLeft(new MouseEvent('mousedown', { clientX: 310 }))
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: 900 }))
    window.dispatchEvent(new MouseEvent('mouseup', { clientX: 900 }))
    expect(panes.leftWidth.value).toBe(420)

    // 右栏分隔线向左拖（clientX 减小）增加右栏宽度
    panes.startDragRight(new MouseEvent('mousedown', { clientX: 900 }))
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: 840 }))
    window.dispatchEvent(new MouseEvent('mouseup', { clientX: 840 }))
    expect(panes.rightWidth.value).toBe(400)

    // 超出下限被钳制在 min
    panes.startDragRight(new MouseEvent('mousedown', { clientX: 840 }))
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: 1400 }))
    window.dispatchEvent(new MouseEvent('mouseup', { clientX: 1400 }))
    expect(panes.rightWidth.value).toBe(240)

    // 重新初始化应恢复持久化值
    scope.stop()
    const scope2 = effectScope()
    const restored = scope2.run(() => useResizablePanes(DEFAULT_OPTS))!
    expect(restored.leftWidth.value).toBe(420)
    expect(restored.rightWidth.value).toBe(240)
    scope2.stop()
  })

  it('键盘 ArrowLeft / ArrowRight 每次步进 16px 并钳制', () => {
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!

    const leftRightEv = new KeyboardEvent('keydown', { key: 'ArrowRight', cancelable: true })
    panes.onKeyResizeLeft(leftRightEv)
    expect(leftRightEv.defaultPrevented).toBe(true)
    expect(panes.leftWidth.value).toBe(276)

    const leftLeftEv = new KeyboardEvent('keydown', { key: 'ArrowLeft', cancelable: true })
    panes.onKeyResizeLeft(leftLeftEv)
    expect(leftLeftEv.defaultPrevented).toBe(true)
    expect(panes.leftWidth.value).toBe(260)

    // 右栏：ArrowLeft 加宽 16px，ArrowRight 变窄 16px
    const rightLeftEv = new KeyboardEvent('keydown', { key: 'ArrowLeft', cancelable: true })
    panes.onKeyResizeRight(rightLeftEv)
    expect(rightLeftEv.defaultPrevented).toBe(true)
    expect(panes.rightWidth.value).toBe(356)

    const rightRightEv = new KeyboardEvent('keydown', { key: 'ArrowRight', cancelable: true })
    panes.onKeyResizeRight(rightRightEv)
    expect(rightRightEv.defaultPrevented).toBe(true)
    expect(panes.rightWidth.value).toBe(340)

    // 持久化检查
    const saved = JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}')
    expect(saved).toEqual({ left: 260, right: 340 })
    scope.stop()
  })

  it('resetLeft / resetRight 恢复默认值并更新持久化', () => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ left: 380, right: 480 }))
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!
    expect(panes.leftWidth.value).toBe(380)
    expect(panes.rightWidth.value).toBe(480)

    panes.resetLeft()
    expect(panes.leftWidth.value).toBe(260)
    expect(JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}')).toEqual({ left: 260, right: 480 })

    panes.resetRight()
    expect(panes.rightWidth.value).toBe(340)
    expect(JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}')).toEqual({ left: 260, right: 340 })
    scope.stop()
  })

  it('pointercancel 与 window blur 中止拖拽，避免后续移动继续改写栏宽', () => {
    const scope = effectScope()
    const panes = scope.run(() => useResizablePanes(DEFAULT_OPTS))!

    panes.startDragLeft({ type: 'pointerdown', clientX: 260, preventDefault: () => {} } as PointerEvent)
    window.dispatchEvent(new Event('pointercancel'))
    window.dispatchEvent(Object.assign(new Event('pointermove'), { clientX: 380 }))
    expect(panes.leftWidth.value).toBe(260)

    panes.startDragRight(new MouseEvent('mousedown', { clientX: 900 }))
    window.dispatchEvent(new Event('blur'))
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: 760 }))
    expect(panes.rightWidth.value).toBe(340)
    scope.stop()
  })
})
