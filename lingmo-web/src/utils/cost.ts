/** 未计价模型后端按 0 记账，但显示成 0 元会让读者误以为真的免费；用破折号标注未知。 */
export function formatCostCell(cost: string | number | null | undefined, priced: boolean): string {
  if (!priced) return '—'
  return cost === null || cost === undefined ? '—' : String(cost)
}
