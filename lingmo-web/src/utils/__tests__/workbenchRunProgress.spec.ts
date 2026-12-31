import { describe, expect, it } from 'vitest'
import { computeWorkbenchRunProgress } from '../workbenchRunProgress'
import type { WorkbenchActiveRun } from '@/api/books'

function makeRun(overrides: Partial<WorkbenchActiveRun> = {}): WorkbenchActiveRun {
  return {
    runId: 1,
    status: 'RUNNING',
    waitingReason: null,
    startOrdinal: 1,
    endOrdinal: 8,
    totalChapters: 8,
    completedChapters: 0,
    adoptedChapters: 0,
    blockedChapters: 0,
    ...overrides,
  }
}

describe('computeWorkbenchRunProgress', () => {
  it('空值或总章数非正时返回 null，避免 NaN 或除零', () => {
    expect(computeWorkbenchRunProgress(null)).toBeNull()
    expect(computeWorkbenchRunProgress(undefined)).toBeNull()
    expect(computeWorkbenchRunProgress(makeRun({ totalChapters: 0 }))).toBeNull()
    expect(computeWorkbenchRunProgress(makeRun({ totalChapters: -3 }))).toBeNull()
  })

  it('已生成多于已采用时返回双段百分比与双段中文文案', () => {
    expect(
      computeWorkbenchRunProgress(
        makeRun({ completedChapters: 6, adoptedChapters: 0, totalChapters: 8 }),
      ),
    ).toEqual({
      total: 8,
      completed: 6,
      adopted: 0,
      completedPercent: 75,
      adoptedPercent: 0,
      label: '已生成 6/8 · 已采用 0/8',
    })
  })

  it('已生成等于已采用时返回单段已采用文案', () => {
    expect(
      computeWorkbenchRunProgress(
        makeRun({ completedChapters: 4, adoptedChapters: 4, totalChapters: 8 }),
      ),
    ).toEqual({
      total: 8,
      completed: 4,
      adopted: 4,
      completedPercent: 50,
      adoptedPercent: 50,
      label: '已采用 4/8',
    })
  })

  it('越界计数值钳制在 0–100% 且保证 completed >= adopted 与 completedPercent >= adoptedPercent', () => {
    const overTotal = computeWorkbenchRunProgress(
      makeRun({ completedChapters: 12, adoptedChapters: 3, totalChapters: 8 }),
    )
    expect(overTotal).toEqual({
      total: 8,
      completed: 8,
      adopted: 3,
      completedPercent: 100,
      adoptedPercent: 38,
      label: '已生成 8/8 · 已采用 3/8',
    })

    const negative = computeWorkbenchRunProgress(
      makeRun({ completedChapters: -2, adoptedChapters: -5, totalChapters: 8 }),
    )
    expect(negative).toEqual({
      total: 8,
      completed: 0,
      adopted: 0,
      completedPercent: 0,
      adoptedPercent: 0,
      label: '已采用 0/8',
    })

    const adoptedExceedsCompleted = computeWorkbenchRunProgress(
      makeRun({ completedChapters: 3, adoptedChapters: 6, totalChapters: 8 }),
    )
    expect(adoptedExceedsCompleted).not.toBeNull()
    expect(adoptedExceedsCompleted!.completed).toBeGreaterThanOrEqual(
      adoptedExceedsCompleted!.adopted,
    )
    expect(adoptedExceedsCompleted!.completedPercent).toBeGreaterThanOrEqual(
      adoptedExceedsCompleted!.adoptedPercent,
    )
    expect(adoptedExceedsCompleted).toEqual({
      total: 8,
      completed: 3,
      adopted: 3,
      completedPercent: 38,
      adoptedPercent: 38,
      label: '已采用 3/8',
    })
  })
})
