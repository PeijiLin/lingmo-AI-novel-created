import { describe, expect, it } from 'vitest'
import { pickStudioEntry } from '../studioEntry'

const chapter = (ordinal: number, status: string) => ({ chapterKey: `k${ordinal}`, ordinal, status })

describe('studioEntry · 旧创作台入口落点', () => {
  it('没有任务或任务无章节时返回 null', () => {
    expect(pickStudioEntry([])).toBeNull()
    expect(pickStudioEntry(null)).toBeNull()
    expect(pickStudioEntry([{ runId: 1, chapters: [] }])).toBeNull()
  })

  it('优先 READY，其次 RUNNING / NEEDS_ATTENTION / ADOPTED', () => {
    expect(pickStudioEntry([{
      runId: 7,
      chapters: [chapter(1, 'ADOPTED'), chapter(2, 'RUNNING'), chapter(3, 'READY')],
    }])).toEqual({ runId: 7, chapterKey: 'k3' })
    expect(pickStudioEntry([{
      runId: 7,
      chapters: [chapter(1, 'PENDING'), chapter(2, 'NEEDS_ATTENTION')],
    }])).toEqual({ runId: 7, chapterKey: 'k2' })
  })

  it('指定章序命中任一任务范围时进入该章', () => {
    const runs = [
      { runId: 26, chapters: [chapter(5, 'PENDING')] },
      { runId: 20, chapters: [chapter(1, 'READY'), chapter(2, 'ADOPTED')] },
    ]
    expect(pickStudioEntry(runs, 2)).toEqual({ runId: 20, chapterKey: 'k2' })
  })

  it('指定章序不在范围内时按默认规则选择', () => {
    const runs = [{ runId: 20, chapters: [chapter(1, 'READY')] }]
    expect(pickStudioEntry(runs, 99)).toEqual({ runId: 20, chapterKey: 'k1' })
  })

  it('全部待写时退回首个任务的首章', () => {
    const runs = [
      { runId: 26, chapters: [chapter(5, 'PENDING'), chapter(6, 'PENDING')] },
      { runId: 20, chapters: [chapter(1, 'PENDING')] },
    ]
    expect(pickStudioEntry(runs)).toEqual({ runId: 26, chapterKey: 'k5' })
  })
})
