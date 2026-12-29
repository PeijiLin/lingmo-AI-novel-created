import type { WorkbenchActiveRun } from '@/api/books'

export interface WorkbenchRunPill {
  symbol: string
  label: string
  cls: string
}

/**
 * 解析整书运行状态徽标（符号 + 中文文本双编码，禁止仅靠颜色传义）。
 * 优先级：卡点 > 待处理 > 待采用 > 整书待收尾 > 待确认 > 暂停 > 进行中。
 */
export function resolveWorkbenchRunPill(
  run: WorkbenchActiveRun | null | undefined,
): WorkbenchRunPill | null {
  if (!run) return null
  if (run.blockedChapters > 0) {
    return {
      symbol: '!',
      label: `${run.blockedChapters} 处卡点`,
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'NEEDS_ATTENTION') {
    return {
      symbol: '!',
      label: '待处理',
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'READY' && run.completedChapters > run.adoptedChapters) {
    return {
      symbol: '✓',
      label: `待采用 ${run.completedChapters - run.adoptedChapters} 章`,
      cls: 'bg-success-wash text-success border-success/25',
    }
  }
  if (run.status === 'READY') {
    return {
      symbol: '✓',
      label: '整书待收尾',
      cls: 'bg-paper text-ink-indigo border-mist-line',
    }
  }
  if (run.status === 'WAITING_CONFIRMATION') {
    return {
      symbol: '●',
      label: '待确认',
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'PAUSED' || run.status === 'PAUSING') {
    return {
      symbol: '❚❚',
      label: `已暂停 ${run.completedChapters}/${run.totalChapters}`,
      cls: 'bg-paper text-ink-indigo border-mist-line',
    }
  }
  return {
    symbol: '●',
    label: `整书 ${run.completedChapters}/${run.totalChapters}`,
    cls: 'bg-ink-indigo/10 text-ink-indigo border-ink-indigo/20',
  }
}
