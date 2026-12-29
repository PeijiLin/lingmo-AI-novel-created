import { describe, expect, it } from 'vitest'
import { resolveWorkbenchRunPill } from '../workbenchRunPill'
import type { WorkbenchActiveRun } from '@/api/books'

function makeRun(overrides: Partial<WorkbenchActiveRun> = {}): WorkbenchActiveRun {
  return {
    runId: 1,
    status: 'RUNNING',
    waitingReason: null,
    startOrdinal: 1,
    endOrdinal: 8,
    totalChapters: 8,
    completedChapters: 3,
    adoptedChapters: 0,
    blockedChapters: 0,
    ...overrides,
  }
}

describe('resolveWorkbenchRunPill', () => {
  it('activeRun 为空时返回 null', () => {
    expect(resolveWorkbenchRunPill(null)).toBeNull()
    expect(resolveWorkbenchRunPill(undefined)).toBeNull()
  })

  it('存在卡点章节时优先返回警告态卡点徽标', () => {
    expect(resolveWorkbenchRunPill(makeRun({ status: 'NEEDS_ATTENTION', blockedChapters: 2 }))).toEqual({
      symbol: '!',
      label: '2 处卡点',
      cls: 'bg-warning-wash text-warning border-warning/25',
    })
    expect(resolveWorkbenchRunPill(makeRun({ status: 'READY', completedChapters: 8, adoptedChapters: 2, blockedChapters: 1 }))).toEqual({
      symbol: '!',
      label: '1 处卡点',
      cls: 'bg-warning-wash text-warning border-warning/25',
    })
  })

  it('NEEDS_ATTENTION 且无卡点章节时返回待处理警告徽标', () => {
    expect(resolveWorkbenchRunPill(makeRun({ status: 'NEEDS_ATTENTION', blockedChapters: 0 }))).toEqual({
      symbol: '!',
      label: '待处理',
      cls: 'bg-warning-wash text-warning border-warning/25',
    })
  })

  it('READY 且有未采用章节时返回成功态待采用徽标', () => {
    expect(resolveWorkbenchRunPill(makeRun({ status: 'READY', completedChapters: 6, adoptedChapters: 2 }))).toEqual({
      symbol: '✓',
      label: '待采用 4 章',
      cls: 'bg-success-wash text-success border-success/25',
    })
  })

  it('READY 且 completedChapters <= adoptedChapters 时返回整书待收尾而非进行中', () => {
    expect(resolveWorkbenchRunPill(makeRun({ status: 'READY', completedChapters: 6, adoptedChapters: 6 }))).toEqual({
      symbol: '✓',
      label: '整书待收尾',
      cls: 'bg-paper text-ink-indigo border-mist-line',
    })
    expect(resolveWorkbenchRunPill(makeRun({ status: 'READY', completedChapters: 4, adoptedChapters: 5 }))).toEqual({
      symbol: '✓',
      label: '整书待收尾',
      cls: 'bg-paper text-ink-indigo border-mist-line',
    })
  })

  it('WAITING_CONFIRMATION 返回警告态待确认徽标', () => {
    expect(resolveWorkbenchRunPill(makeRun({ status: 'WAITING_CONFIRMATION' }))).toEqual({
      symbol: '●',
      label: '待确认',
      cls: 'bg-warning-wash text-warning border-warning/25',
    })
  })

  it('PAUSED 与 PAUSING 返回中性暂停进度徽标', () => {
    for (const status of ['PAUSED', 'PAUSING']) {
      expect(resolveWorkbenchRunPill(makeRun({ status, completedChapters: 5, totalChapters: 12 }))).toEqual({
        symbol: '❚❚',
        label: '已暂停 5/12',
        cls: 'bg-paper text-ink-indigo border-mist-line',
      })
    }
  })

  it('其他进行中状态返回默认整书进度徽标', () => {
    expect(resolveWorkbenchRunPill(makeRun({ status: 'RUNNING', completedChapters: 3, totalChapters: 8 }))).toEqual({
      symbol: '●',
      label: '整书 3/8',
      cls: 'bg-ink-indigo/10 text-ink-indigo border-ink-indigo/20',
    })
    expect(resolveWorkbenchRunPill(makeRun({ status: 'GENERATING', completedChapters: 0, totalChapters: 10 }))).toEqual({
      symbol: '●',
      label: '整书 0/10',
      cls: 'bg-ink-indigo/10 text-ink-indigo border-ink-indigo/20',
    })
  })
})
