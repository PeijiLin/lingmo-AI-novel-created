import { describe, expect, it } from 'vitest'
import { chapterLabel, parseChapterNumber } from '../readerChapters'

describe('chapterLabel 章号去重', () => {
  it('章名自带编号且与章号一致时保持单编号', () => {
    expect(chapterLabel('第1章 雨夜来信', 1)).toBe('第1章 雨夜来信')
    expect(chapterLabel('第十二章 旧事', 12)).toBe('第十二章 旧事')
  })

  it('数据里残留的双编号被压成一次', () => {
    expect(chapterLabel('第1章 第1章 雨夜来信', 1)).toBe('第1章 雨夜来信')
  })

  it('无编号章名按章号补一次编号', () => {
    expect(chapterLabel('雨夜来信', 1)).toBe('第1章 雨夜来信')
    expect(chapterLabel('雨夜来信', undefined)).toBe('雨夜来信')
  })

  it('章名编号与章号冲突时尊重作者原题', () => {
    expect(chapterLabel('第三章 偏差', 1)).toBe('第三章 偏差')
  })

  it('章名只有编号本身或为空时的边界', () => {
    expect(chapterLabel('第一章', 1)).toBe('第一章')
    expect(chapterLabel('', 3)).toBe('第3章')
    expect(chapterLabel(null, undefined)).toBe('')
  })
})

describe('parseChapterNumber 中文数字解析', () => {
  it('阿拉伯与常见中文数字', () => {
    expect(parseChapterNumber('第1章')).toBe(1)
    expect(parseChapterNumber('第21章')).toBe(21)
    expect(parseChapterNumber('第十章')).toBe(10)
    expect(parseChapterNumber('第十二章')).toBe(12)
    expect(parseChapterNumber('第二十三章')).toBe(23)
    expect(parseChapterNumber('第一百章')).toBe(100)
  })

  it('解析不了返回 null', () => {
    expect(parseChapterNumber('第廿三章')).toBeNull()
    expect(parseChapterNumber('正文章')).toBeNull()
  })
})
