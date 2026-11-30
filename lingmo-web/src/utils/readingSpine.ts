/**
 * 书脊墨线的纯计算：刻度采样与墨滴位置。
 * 不依赖 DOM，便于单测；章节数很大时等距采样，避免渲染上千个刻度。
 */

export const SPINE_MAX_TICKS = 80

export function clamp01(value: number): number {
  if (!Number.isFinite(value)) return 0
  return Math.min(1, Math.max(0, value))
}

/** 章节索引列表；当前章一定保留，超过上限时等距采样。 */
export function spineTicks(
  total: number,
  currentIndex: number,
  maxTicks = SPINE_MAX_TICKS,
): number[] {
  if (!Number.isFinite(total) || total <= 0) return []
  const limit = Math.max(2, Math.floor(maxTicks))
  if (total <= limit) return Array.from({ length: total }, (_, i) => i)

  const step = (total - 1) / (limit - 1)
  const ticks = new Set<number>()
  for (let i = 0; i < limit; i += 1) ticks.add(Math.round(i * step))
  if (Number.isInteger(currentIndex) && currentIndex >= 0 && currentIndex < total) {
    ticks.add(currentIndex)
  }
  return [...ticks].sort((a, b) => a - b)
}

/** 墨滴在书脊上的相对位置 0..1：每章占 1/total，章内按滚动进度继续下移。 */
export function spinePosition(index: number, total: number, progress = 0): number {
  if (!Number.isFinite(total) || total <= 0) return 0
  const i = Number.isFinite(index) ? Math.min(Math.max(index, 0), total - 1) : 0
  return clamp01((i + clamp01(progress)) / total)
}
