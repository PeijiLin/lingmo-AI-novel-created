import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { downloadBlobFile } from '../download'

describe('downloadBlobFile', () => {
  let createObjectURL: ReturnType<typeof vi.fn>
  let revokeObjectURL: ReturnType<typeof vi.fn>

  beforeEach(() => {
    createObjectURL = vi.fn(() => 'blob:mock')
    revokeObjectURL = vi.fn()
    Object.assign(URL, { createObjectURL, revokeObjectURL })
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('以给定文件名触发下载并在点击后释放对象 URL', () => {
    vi.useFakeTimers()
    const blob = new Blob(['正文'], { type: 'text/markdown;charset=utf-8' })

    downloadBlobFile(blob, '雾港夜行-发布版.md')

    expect(createObjectURL).toHaveBeenCalledWith(blob)
    const clickSpy = HTMLAnchorElement.prototype.click as ReturnType<typeof vi.fn>
    expect(clickSpy).toHaveBeenCalledTimes(1)
    vi.advanceTimersByTime(0)
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:mock')
    vi.useRealTimers()
  })

  it('非法文件名字符被替换为连字符', () => {
    const blob = new Blob(['正文'], { type: 'text/plain;charset=utf-8' })
    const created: HTMLAnchorElement[] = []
    const originalCreate = document.createElement.bind(document)
    vi.spyOn(document, 'createElement').mockImplementation((tag: string, options?: unknown) => {
      const el = originalCreate(tag, options as never)
      if (tag === 'a') created.push(el as HTMLAnchorElement)
      return el
    })

    downloadBlobFile(blob, '雾/港:夜行?.txt')

    expect(created[0]?.download).toBe('雾-港-夜行-.txt')
  })
})
