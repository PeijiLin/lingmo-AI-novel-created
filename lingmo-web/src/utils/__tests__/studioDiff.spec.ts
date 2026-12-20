import { describe, expect, it } from 'vitest'
import { diffParagraphs, diffStats } from '../studioDiff'

describe('studioDiff · 版本对照', () => {
  it('完全相同的正文全部标为 same', () => {
    const lines = diffParagraphs('甲。\n乙。', '甲。\n乙。')
    expect(lines).toEqual([
      { kind: 'same', text: '甲。' },
      { kind: 'same', text: '乙。' },
    ])
    expect(diffStats(lines)).toEqual({ added: 0, removed: 0, addedLines: 0, removedLines: 0 })
  })

  it('改动一段时输出删旧段 + 加新段，其余段保持 same', () => {
    const lines = diffParagraphs('开场。\n中段有问题。\n收尾。', '开场。\n中段已修好。\n收尾。')
    expect(lines.map((line) => line.kind)).toEqual(['same', 'remove', 'add', 'same'])
    expect(lines[1].text).toBe('中段有问题。')
    expect(lines[2].text).toBe('中段已修好。')
    const stats = diffStats(lines)
    expect(stats.removed).toBe('中段有问题。'.length)
    expect(stats.added).toBe('中段已修好。'.length)
    expect(stats.removedLines).toBe(1)
    expect(stats.addedLines).toBe(1)
  })

  it('插入与删除段落分别标为 add / remove，空行不计入段落', () => {
    const lines = diffParagraphs('甲。\n\n乙。', '甲。\n乙。\n丙。')
    expect(lines).toEqual([
      { kind: 'same', text: '甲。' },
      { kind: 'same', text: '乙。' },
      { kind: 'add', text: '丙。' },
    ])
    const removed = diffParagraphs('甲。\n乙。', '甲。')
    expect(removed).toEqual([
      { kind: 'same', text: '甲。' },
      { kind: 'remove', text: '乙。' },
    ])
  })

  it('空输入安全：null/空串按无段落处理', () => {
    expect(diffParagraphs(null, '甲。')).toEqual([{ kind: 'add', text: '甲。' }])
    expect(diffParagraphs('甲。', '')).toEqual([{ kind: 'remove', text: '甲。' }])
    expect(diffParagraphs(undefined, null)).toEqual([])
  })
})
