import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createContentBatcher } from '../contentBatcher'
import type { SseEvent } from '../sse'

/**
 * content 合批器（第三期 S3）：窗口内多次 content 合为一发；
 * 非 content 事件穿透前先 flush 保序；dispose 丢弃未发缓冲（中止语义）。
 */
describe('contentBatcher', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => vi.useRealTimers())

  function setup() {
    const received: SseEvent[] = []
    const batcher = createContentBatcher((e) => received.push(e))
    return { received, batcher }
  }

  it('窗口内多次 content 合并为一发', () => {
    const { received, batcher } = setup()
    batcher.push({ type: 'content', text: '你好' })
    batcher.push({ type: 'content', text: '世界' })
    expect(received).toHaveLength(0)
    vi.advanceTimersByTime(80)
    expect(received).toEqual([{ type: 'content', text: '你好世界' }])
  })

  it('攒满字符阈值立即发出不等窗口', () => {
    const { received, batcher } = setup()
    batcher.push({ type: 'content', text: '字'.repeat(256) })
    expect(received).toEqual([{ type: 'content', text: '字'.repeat(256) }])
  })

  it('非 content 事件先 flush 缓冲再穿透（保序）', () => {
    const { received, batcher } = setup()
    batcher.push({ type: 'content', text: '旧稿' })
    batcher.push({ type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 1 } })
    expect(received).toEqual([
      { type: 'content', text: '旧稿' },
      { type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 1 } },
    ])
  })

  it('flush 立即发出尾批，dispose 丢弃未发缓冲', () => {
    const { received, batcher } = setup()
    batcher.push({ type: 'content', text: '尾巴' })
    batcher.flush()
    expect(received).toEqual([{ type: 'content', text: '尾巴' }])
    batcher.push({ type: 'content', text: '未发' })
    batcher.dispose()
    vi.advanceTimersByTime(200)
    expect(received).toHaveLength(1)
  })
})
