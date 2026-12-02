import { describe, expect, it } from 'vitest'
import { countReadingBooks } from '../bookshelf'

describe('countReadingBooks 书架在读计数', () => {
  it('书架为空时本地残留进度不算在读', () => {
    expect(countReadingBooks([], { 3: 120 })).toBe(0)
  })

  it('只统计书架里真实存在且有进度的书', () => {
    const books = [{ id: 3 }, { id: 4 }, { id: 5 }]
    const progress = { 3: 120, 5: 0, 99: 400 }
    expect(countReadingBooks(books, progress)).toBe(1)
  })

  it('本地没有进度时计数为 0', () => {
    expect(countReadingBooks([{ id: 3 }], {})).toBe(0)
  })
})
