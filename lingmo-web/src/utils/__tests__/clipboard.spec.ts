import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { copyPlainText } from '../clipboard'

describe('copyPlainText', () => {
  beforeEach(() => {
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: vi.fn().mockResolvedValue(undefined) },
      configurable: true,
    })
  })
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('空文本直接返回 false，不触碰剪贴板', async () => {
    await expect(copyPlainText('')).resolves.toBe(false)
    expect(navigator.clipboard.writeText).not.toHaveBeenCalled()
  })

  it('优先使用 Clipboard API', async () => {
    await expect(copyPlainText('正文')).resolves.toBe(true)
    expect(navigator.clipboard.writeText).toHaveBeenCalledWith('正文')
  })

  it('Clipboard 被拒绝时回退 execCommand', async () => {
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: vi.fn().mockRejectedValue(new Error('denied')) },
      configurable: true,
    })
    const exec = vi.fn().mockReturnValue(true)
    Object.defineProperty(document, 'execCommand', { value: exec, configurable: true })

    await expect(copyPlainText('回退文本')).resolves.toBe(true)
    expect(exec).toHaveBeenCalledWith('copy')
  })
})
