import { describe, expect, it } from 'vitest'
import { pickStudioEntry, type StudioRunChapters } from '../studioEntry'

function run(runId: number, chapters: StudioRunChapters['chapters']): StudioRunChapters {
  return { runId, chapters }
}

describe('pickStudioEntry · /creator/:id 章节创作台落点', () => {
  it('指定 chapterKey 时跨任务命中对应章节', () => {
    const runs = [
      run(20, [{ chapterKey: 'k1', ordinal: 1, status: 'READY' }]),
      run(26, [{ chapterKey: 'k5', ordinal: 5, status: 'PENDING' }]),
    ]
    expect(pickStudioEntry(runs, { chapterKey: 'k5' })).toEqual({ runId: 26, chapterKey: 'k5' })
  })

  it('指定章序时跨任务命中对应章节，不被前一个任务的 READY 章抢先', () => {
    const runs = [
      run(20, [{ chapterKey: 'k1', ordinal: 1, status: 'READY' }]),
      run(26, [{ chapterKey: 'k5', ordinal: 5, status: 'NEEDS_ATTENTION' }]),
    ]
    expect(pickStudioEntry(runs, { ordinal: 5 })).toEqual({ runId: 26, chapterKey: 'k5' })
  })

  it('未指定章节时按 READY > RUNNING > NEEDS_ATTENTION > ADOPTED 选择', () => {
    const runs = [
      run(1, [{ chapterKey: 'a', ordinal: 1, status: 'PENDING' }]),
      run(2, [
        { chapterKey: 'b', ordinal: 2, status: 'ADOPTED' },
        { chapterKey: 'c', ordinal: 3, status: 'NEEDS_ATTENTION' },
      ]),
      run(3, [{ chapterKey: 'd', ordinal: 4, status: 'READY' }]),
    ]
    expect(pickStudioEntry(runs)).toEqual({ runId: 3, chapterKey: 'd' })
  })

  it('全部待写时回退到第一个任务的首章', () => {
    const runs = [
      run(5, [{ chapterKey: 'k5', ordinal: 5, status: 'PENDING' }]),
      run(6, [{ chapterKey: 'k6', ordinal: 6, status: 'PENDING' }]),
    ]
    expect(pickStudioEntry(runs)).toEqual({ runId: 5, chapterKey: 'k5' })
  })

  it('无任务或无章节时返回 null（回退旧创作台）', () => {
    expect(pickStudioEntry(null)).toBeNull()
    expect(pickStudioEntry([])).toBeNull()
    expect(pickStudioEntry([run(1, [])])).toBeNull()
  })
})
