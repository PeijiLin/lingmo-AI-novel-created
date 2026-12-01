import { describe, expect, it, beforeEach } from 'vitest'
import { addAnnotation, listAnnotations, removeAnnotation, renderAnnotatedText } from '../annotations'

describe('annotations', () => {
  beforeEach(() => localStorage.clear())

  it('增查删与跨书跨章隔离', () => {
    const a = addAnnotation({ bookId: 1, chapterId: 2, quote: '甲', note: '朱批' })
    addAnnotation({ bookId: 2, chapterId: 2, quote: '乙', note: 'x' })
    expect(listAnnotations(1, 2)).toHaveLength(1)
    expect(listAnnotations(1, 2)[0].note).toBe('朱批')
    removeAnnotation(a.id)
    expect(listAnnotations(1, 2)).toHaveLength(0)
    expect(listAnnotations(2, 2)).toHaveLength(1)
  })

  it('坏 JSON 返回空', () => {
    localStorage.setItem('novel_annotations', '{not json')
    expect(listAnnotations(1)).toEqual([])
  })

  it('renderAnnotatedText 重复 quote 只标首次且文本无损', () => {
    const ann = { id: 'a', bookId: 1, chapterId: 1, quote: '甲', note: '', createdAt: 1 }
    const segs = renderAnnotatedText('甲见甲', [ann])
    expect(segs).toEqual([{ text: '甲', annotationId: 'a' }, { text: '见甲' }])
    const joined = segs.map((s) => s.text).join('')
    expect(joined).toBe('甲见甲')
  })
})
