import { describe, expect, it } from 'vitest'
import { mergeGeneratedDraft, type DraftFields } from '../chapterCreate'

describe('mergeGeneratedDraft AI 字段只作为建议', () => {
  const generated: DraftFields = {
    title: '雾锁归航',
    synopsis: 'AI 写的简介',
    body: 'AI 写的正文',
  }

  it('用户已填的字段不被覆盖，AI 值进入建议', () => {
    const result = mergeGeneratedDraft(
      { title: '第二章 无人签收', synopsis: '我的简介', body: '我的正文' },
      generated,
    )
    expect(result.form).toEqual({
      title: '第二章 无人签收',
      synopsis: '我的简介',
      body: '我的正文',
    })
    expect(result.suggestions).toEqual(generated)
  })

  it('空字段由 AI 建议填充', () => {
    const result = mergeGeneratedDraft({ title: '', synopsis: '', body: '' }, generated)
    expect(result.form).toEqual(generated)
  })
})
