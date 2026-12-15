import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  clearPendingNotes,
  loadPendingNotes,
  PENDING_NOTE_MAX_AGE_MS,
  savePendingNotes,
  type PendingNoteRecord,
} from '../pendingNotes'

function record(overrides: Partial<PendingNoteRecord> = {}): PendingNoteRecord {
  return {
    key: 'k-1',
    kind: '续写',
    label: '本章末尾',
    text: '生成的正文',
    anchorPos: 0,
    savedAt: Date.now(),
    ...overrides,
  }
}

/** DEF-07：待采纳朱批按「书:章」持久化，刷新后可恢复 */
describe('pendingNotes 持久化', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-12-15T20:00:00Z'))
  })
  afterEach(() => {
    vi.useRealTimers()
    localStorage.clear()
  })

  it('保存后可按书+章读回；清空后读回为空', () => {
    savePendingNotes(1, 11, [record()])
    expect(loadPendingNotes(1, 11)).toHaveLength(1)
    expect(loadPendingNotes(1, 11)[0].key).toBe('k-1')
    // 其它章互不串扰
    expect(loadPendingNotes(1, 12)).toHaveLength(0)
    expect(loadPendingNotes(2, 11)).toHaveLength(0)

    clearPendingNotes(1, 11)
    expect(loadPendingNotes(1, 11)).toHaveLength(0)
  })

  it('空列表保存等于清除；超上限只留前 10 条', () => {
    savePendingNotes(1, 11, [record()])
    savePendingNotes(1, 11, [])
    expect(loadPendingNotes(1, 11)).toHaveLength(0)

    const many = Array.from({ length: 15 }, (_, i) => record({ key: `k-${i}` }))
    savePendingNotes(1, 11, many)
    expect(loadPendingNotes(1, 11)).toHaveLength(10)
  })

  it('脏数据与过期记录静默丢弃', () => {
    const raw = JSON.stringify([
      record(),
      { key: 'x', kind: '审校', label: 'l', text: 't', anchorPos: 0, savedAt: Date.now() }, // 合法对照
      'not-an-object',
      { kind: '续写', label: 'l', text: 't', anchorPos: 0, savedAt: Date.now() }, // 缺 key
      { key: 'b', kind: '越权', label: 'l', text: 't', anchorPos: 0, savedAt: Date.now() }, // 非法 kind
      { key: 'c', kind: '续写', label: 'l', text: '', anchorPos: 0, savedAt: Date.now() }, // 空正文
      { key: 'd', kind: '续写', label: 'l', text: 't', anchorPos: 0, savedAt: 'NaN' }, // 脏 savedAt
    ])
    localStorage.setItem('guest:novel_pending_notes:1:11', raw)
    expect(loadPendingNotes(1, 11)).toHaveLength(2)

    // 过期：savedAt 超过 30 天
    localStorage.setItem('guest:novel_pending_notes:1:12', JSON.stringify([
      record({ key: 'old', savedAt: Date.now() - PENDING_NOTE_MAX_AGE_MS - 1000 }),
    ]))
    expect(loadPendingNotes(1, 12)).toHaveLength(0)
  })

  it('损坏的 JSON 读回空数组，不影响主流程', () => {
    localStorage.setItem('guest:novel_pending_notes:1:11', '{oops')
    expect(loadPendingNotes(1, 11)).toEqual([])
  })
})
