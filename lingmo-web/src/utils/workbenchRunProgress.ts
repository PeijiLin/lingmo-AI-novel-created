import type { WorkbenchActiveRun } from '@/api/books'

/**
 * 整书运行双段进度计算结果（已生成 vs 已采用）。
 * 始终满足 0 <= adopted <= completed <= total 且 0 <= adoptedPercent <= completedPercent <= 100。
 */
export interface WorkbenchRunProgress {
  total: number
  completed: number
  adopted: number
  completedPercent: number
  adoptedPercent: number
  label: string
}

function clampCount(value: number, max: number): number {
  if (!Number.isFinite(value)) return 0
  return Math.min(max, Math.max(0, Math.round(value)))
}

/**
 * 计算工作台整书运行双段进度，防止除零/NaN 以及后端瞬态越界计数导致进度条错位。
 * 当 adopted > completed 时以 completed 为上限收敛，避免虚报已采用章数高于已生成章数。
 */
export function computeWorkbenchRunProgress(
  run: WorkbenchActiveRun | null | undefined,
): WorkbenchRunProgress | null {
  if (!run || !Number.isFinite(run.totalChapters)) return null
  const total = Math.floor(run.totalChapters)
  if (total <= 0) return null

  const completed = clampCount(run.completedChapters, total)
  const adopted = clampCount(run.adoptedChapters, completed)
  const completedPercent = Math.min(100, Math.max(0, Math.round((completed / total) * 100)))
  const adoptedPercent = Math.min(
    completedPercent,
    Math.max(0, Math.round((adopted / total) * 100)),
  )
  const label =
    completed > adopted
      ? `已生成 ${completed}/${total} · 已采用 ${adopted}/${total}`
      : `已采用 ${adopted}/${total}`

  return {
    total,
    completed,
    adopted,
    completedPercent,
    adoptedPercent,
    label,
  }
}
