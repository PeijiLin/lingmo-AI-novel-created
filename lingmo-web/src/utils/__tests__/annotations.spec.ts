import { describe, expect, it, beforeEach } from 'vitest'
import { addAnnotation, listAnnotations, mergeCloudAnnotations, removeAnnotation, renderAnnotatedText } from '../annotations'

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

  it('mergeCloudAnnotations 只并入本地缺失的云端批注且不重复', () => {
    addAnnotation({ bookId: 1, chapterId: 2, quote: '甲', note: '本地' })
    const added = mergeCloudAnnotations([
      { id: 'cloud-1', bookId: 1, chapterId: 2, quote: '乙', note: '云端', createdAt: 100 },
      { id: 'cloud-2', bookId: 1, chapterId: 3, quote: '丙', note: '云端2', createdAt: 101 },
    ])
    expect(added).toBe(2)
    expect(listAnnotations(1)).toHaveLength(3)
    // 幂等：再次合并同批云端数据不重复加入
    expect(mergeCloudAnnotations([
      { id: 'cloud-1', bookId: 1, chapterId: 2, quote: '乙', note: '云端', createdAt: 100 },
    ])).toBe(0)
    expect(listAnnotations(1)).toHaveLength(3)
  })

  it('坏 JSON 返回空', () => {
    localStorage.setItem('guest:novel_annotations', '{not json')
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
