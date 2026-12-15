import { describe, expect, it } from 'vitest'
import { safeRedirect } from '../redirect'

describe('safeRedirect 站内路径白名单（DEF-16）', () => {
  it('合法站内路径原样保留', () => {
    expect(safeRedirect('/workbench')).toBe('/workbench')
    expect(safeRedirect('/reader/3?chapterId=9')).toBe('/reader/3?chapterId=9')
    expect(safeRedirect('/graph/3#top')).toBe('/graph/3#top')
  })

  it('协议相对/反斜杠/外链/控制字符一律回退', () => {
    expect(safeRedirect('//evil.com/evil')).toBe('/workbench')
    expect(safeRedirect('/\\evil.com')).toBe('/workbench')
    expect(safeRedirect('https://evil.com')).toBe('/workbench')
    expect(safeRedirect('javascript:alert(1)')).toBe('/workbench')
    expect(safeRedirect('/ok\nheader')).toBe('/workbench')
  })

  it('非字符串与登录页自身回退', () => {
    expect(safeRedirect(undefined)).toBe('/workbench')
    expect(safeRedirect(123)).toBe('/workbench')
    expect(safeRedirect('/login')).toBe('/workbench')
    expect(safeRedirect('/login?redirect=/creator/1')).toBe('/workbench')
  })
})
