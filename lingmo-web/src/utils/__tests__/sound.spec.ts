import { describe, expect, it, beforeEach, vi } from 'vitest'
import { playSound, setSoundEnabled, isSoundEnabled } from '../sound'

describe('sound', () => {
  beforeEach(() => localStorage.clear())

  it('默认关闭', () => {
    expect(isSoundEnabled()).toBe(false)
  })

  it('playSound 关闭时不创建 AudioContext', () => {
    const Ctor = vi.fn()
    vi.stubGlobal('AudioContext', Ctor)
    playSound('pageTurn')
    expect(Ctor).not.toHaveBeenCalled()
    vi.unstubAllGlobals()
  })

  it('开启后创建振荡器', () => {
    setSoundEnabled(true)
    const osc = { start: vi.fn(), stop: vi.fn(), connect: vi.fn(), type: '', frequency: { setValueAtTime: vi.fn(), exponentialRampToValueAtTime: vi.fn() } }
    const gain = { connect: vi.fn(), gain: { setValueAtTime: vi.fn(), exponentialRampToValueAtTime: vi.fn() } }
    const ctx = { currentTime: 0, state: 'running', createOscillator: vi.fn(() => osc), createGain: vi.fn(() => gain), destination: {} }
    vi.stubGlobal('AudioContext', vi.fn(() => ctx))
    playSound('seal')
    expect(ctx.createOscillator).toHaveBeenCalled()
    expect(osc.start).toHaveBeenCalled()
    vi.unstubAllGlobals()
  })
})
