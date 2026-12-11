import type { BookCategoryVo } from '@/api/types'
import type { ComboboxOption } from '@/components/ui'

/**
 * 把分类库按作品方向分组的结果摊平为 Combobox 选项。
 * 只保留非空、长度不超过 work_direction(VARCHAR(20)) 的分类名，并按名称去重。
 */
/**
 * 分类下拉选项（B3）：value 为分类 id 字符串（与建书/编辑 payload 的 categoryId 对应）。
 * 指定 direction 时只返回该方向分组；未指定或无匹配时摊平全部分类并以「方向 · 分类名」标注，
 * 避免跨方向同名混淆。无 id 或空白分类名跳过。
 */
export function toCategorySelectOptions(
  map: Record<string, BookCategoryVo[]> | null | undefined,
  direction?: string,
): ComboboxOption[] {
  const groups = map ?? {}
  const matched = direction ? groups[direction] : undefined
  const entries: Array<{ direction: string; category: BookCategoryVo }> = []
  if (matched?.length) {
    for (const category of matched) entries.push({ direction: direction!, category })
  } else {
    for (const [dir, categories] of Object.entries(groups)) {
      for (const category of categories ?? []) entries.push({ direction: dir, category })
    }
  }
  const options: ComboboxOption[] = []
  for (const { direction: dir, category } of entries) {
    const name = category.categoryName?.trim()
    if (!name || category.id == null) continue
    options.push({ label: matched?.length ? name : `${dir} · ${name}`, value: String(category.id) })
  }
  return options
}

export function toCategoryOptions(
  map: Record<string, BookCategoryVo[]> | null | undefined,
): ComboboxOption[] {
  const seen = new Set<string>()
  const options: ComboboxOption[] = []
  for (const category of Object.values(map ?? {}).flat()) {
    const name = category.categoryName?.trim()
    if (!name || name.length > 20 || seen.has(name)) continue
    seen.add(name)
    options.push({ label: name, value: name })
  }
  return options
}
