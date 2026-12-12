import { describe, expect, it } from 'vitest'
import { estimateWholeBookWords } from '../wholeBookWords'

describe('estimateWholeBookWords 整书字数联动', () => {
  it('三项齐全时给出预估与是否一致', () => {
    expect(estimateWholeBookWords('12', '2500', '30000')).toEqual({
      chapters: 12,
      perChapter: 2500,
      estimate: 30000,
      alignedTotal: '30000',
      mismatch: false,
    })
    expect(estimateWholeBookWords('10', '2000', '30000')?.mismatch).toBe(true)
    expect(estimateWholeBookWords('10', '2000', '30000')?.alignedTotal).toBe('20000')
  })

  it('任一非正整数时返回 null', () => {
    expect(estimateWholeBookWords('', '2500', '30000')).toBeNull()
    expect(estimateWholeBookWords('12', 'abc', '30000')).toBeNull()
    expect(estimateWholeBookWords('0', '2500', '0')).toBeNull()
    expect(estimateWholeBookWords('1.5', '2500', '30000')).toBeNull()
  })
})
