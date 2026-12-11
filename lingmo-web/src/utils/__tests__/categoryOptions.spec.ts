import { describe, expect, it } from 'vitest'
import { toCategoryOptions, toCategorySelectOptions } from '../categoryOptions'

describe('toCategoryOptions', () => {
  it('摊平各方向分组为分类选项', () => {
    expect(toCategoryOptions({
      男频: [{ id: 1, categoryName: '玄幻' }],
      女频: [{ id: 2, categoryName: '古代言情' }],
    })).toEqual([
      { label: '玄幻', value: '玄幻' },
      { label: '古代言情', value: '古代言情' },
    ])
  })

  it('空分组或缺失数据返回空列表', () => {
    expect(toCategoryOptions({})).toEqual([])
    expect(toCategoryOptions(null)).toEqual([])
    expect(toCategoryOptions(undefined)).toEqual([])
  })

  it('跨方向同名分类去重并过滤空白名称', () => {
    expect(toCategoryOptions({
      男频: [{ categoryName: '玄幻' }, { categoryName: '   ' }, { categoryName: '' }],
      女频: [{ categoryName: '玄幻' }, { categoryName: '古代言情' }],
    })).toEqual([
      { label: '玄幻', value: '玄幻' },
      { label: '古代言情', value: '古代言情' },
    ])
  })

  it('过滤超过 20 字符的分类名', () => {
    expect(toCategoryOptions({
      男频: [{ categoryName: '一'.repeat(21) }, { categoryName: '仙侠' }],
    })).toEqual([{ label: '仙侠', value: '仙侠' }])
  })
})

describe('toCategorySelectOptions', () => {
  const groups = {
    男频: [{ id: 21, categoryName: '悬疑' }, { id: 22, categoryName: '玄幻' }],
    女频: [{ id: 31, categoryName: '古代言情' }],
  }

  it('指定方向时只返回该方向分类且值为 id 字符串', () => {
    expect(toCategorySelectOptions(groups, '男频')).toEqual([
      { label: '悬疑', value: '21' },
      { label: '玄幻', value: '22' },
    ])
  })

  it('未指定方向时摊平全部分类并以方向前缀标注', () => {
    expect(toCategorySelectOptions(groups)).toEqual([
      { label: '男频 · 悬疑', value: '21' },
      { label: '男频 · 玄幻', value: '22' },
      { label: '女频 · 古代言情', value: '31' },
    ])
  })

  it('方向无匹配时回退全部分类（自由输入方向不锁死分类）', () => {
    expect(toCategorySelectOptions(groups, '自定义方向').map((o) => o.value)).toEqual(['21', '22', '31'])
  })

  it('过滤无 id 或空白名称的分类', () => {
    expect(toCategorySelectOptions({
      男频: [{ categoryName: '无编号' }, { id: 5, categoryName: '  ' }, { id: 6, categoryName: '仙侠' }],
    }, '男频')).toEqual([{ label: '仙侠', value: '6' }])
    expect(toCategorySelectOptions(null)).toEqual([])
    expect(toCategorySelectOptions(undefined)).toEqual([])
  })
})
