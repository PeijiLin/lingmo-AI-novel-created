import { describe, expect, it } from 'vitest'
import { formatCostCell } from '../cost'

describe('formatCostCell', () => {
  it('shows a dash when the model has no configured price', () => {
    expect(formatCostCell('0', false)).toBe('—')
    expect(formatCostCell(0, false)).toBe('—')
  })

  it('keeps the numeric cost when priced', () => {
    expect(formatCostCell('0.024', true)).toBe('0.024')
    expect(formatCostCell(0.024, true)).toBe('0.024')
  })
})
