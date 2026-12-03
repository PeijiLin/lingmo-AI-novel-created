import { describe, expect, it } from 'vitest'
import { isMojibakeText } from '../textEncoding'

describe('isMojibakeText', () => {
  it('detects replacement characters left by a wrong charset decode', () => {
    const garbled = '˼·¼ǰ...'.repeat(10) + '\uFFFD'.repeat(20)
    expect(isMojibakeText(garbled)).toBe(true)
  })

  it('keeps ordinary Chinese prose readable', () => {
    const prose = '海风裹挟着咸腥的水汽，像无数细小的针，扎进艾登的旧大衣里。'
    expect(isMojibakeText(prose)).toBe(false)
  })

  it('ignores empty and very short text', () => {
    expect(isMojibakeText('')).toBe(false)
    expect(isMojibakeText('Hi')).toBe(false)
  })
})
