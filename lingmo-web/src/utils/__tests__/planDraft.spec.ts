import { describe, expect, it } from 'vitest'
import type { BookVolumeSummary } from '@/api/wholeBook'
import { groupDraftChapters } from '../planDraft'

function volume(overrides: Partial<BookVolumeSummary>): BookVolumeSummary {
  return { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, status: 'SUMMARY', ...overrides }
}

describe('groupDraftChapters · 草稿章卡分卷分组', () => {
  it('有卷：按卷区间分组，卷号与区间使用绝对章序', () => {
    const groups = groupDraftChapters(
      [
        volume({ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2 }),
        volume({ volumeKey: 'v2', volumeNo: 2, startOrdinal: 3, endOrdinal: 4 }),
      ],
      4,
      1,
    )
    expect(groups.map((group) => [group.key, group.volumeNo, group.startOrdinal, group.endOrdinal, group.indices])).toEqual([
      ['vol-v1', 1, 1, 2, [0, 1]],
      ['vol-v2', 2, 3, 4, [2, 3]],
    ])
  })

  it('续写规划：startOrdinal=7 时卷区间 7–8 / 9–10 落到下标 0–3', () => {
    const groups = groupDraftChapters(
      [
        volume({ volumeKey: 'v2', volumeNo: 2, startOrdinal: 9, endOrdinal: 10 }),
        volume({ volumeKey: 'v1', volumeNo: 1, startOrdinal: 7, endOrdinal: 8 }),
      ],
      4,
      7,
    )
    expect(groups.map((group) => [group.volumeNo, group.startOrdinal, group.endOrdinal, group.indices])).toEqual([
      [1, 7, 8, [0, 1]],
      [2, 9, 10, [2, 3]],
    ])
  })

  it('无卷：全部章卡归入单一未分卷组', () => {
    const groups = groupDraftChapters([], 3, 1)
    expect(groups).toHaveLength(1)
    expect(groups[0]).toMatchObject({ key: 'flat', volume: null, volumeNo: null, startOrdinal: 1, endOrdinal: 3, indices: [0, 1, 2] })
  })

  it('有卷但追加章节超出卷范围：未覆盖章卡收进末尾 unassigned 组不丢章', () => {
    const groups = groupDraftChapters(
      [volume({ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2 })],
      4,
      1,
    )
    expect(groups.map((group) => [group.key, group.indices])).toEqual([
      ['vol-v1', [0, 1]],
      ['unassigned', [2, 3]],
    ])
    expect(groups[1]).toMatchObject({ volume: null, volumeNo: null, startOrdinal: 3, endOrdinal: 4 })
  })

  it('卷缺起止或空卷被跳过，缺 volumeNo 用卷顺序号', () => {
    const groups = groupDraftChapters(
      [
        volume({ volumeKey: 'bad', volumeNo: 1, startOrdinal: null, endOrdinal: null }),
        volume({ volumeKey: 'empty', volumeNo: 2, startOrdinal: 5, endOrdinal: 6 }),
        volume({ volumeKey: 'v3', volumeNo: null, startOrdinal: 1, endOrdinal: 2 }),
      ],
      2,
      1,
    )
    expect(groups).toHaveLength(1)
    expect(groups[0]).toMatchObject({ key: 'vol-v3', volumeNo: 3, indices: [0, 1] })
  })

  it('章卡为空：返回空分组', () => {
    expect(groupDraftChapters([volume({})], 0, 1)).toEqual([])
  })
})
