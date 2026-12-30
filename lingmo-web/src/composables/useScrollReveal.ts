/**
 * 安全的滚动渐显组合函数。
 *
 * 仅在支持 IntersectionObserver 且用户未减弱动效时启用隐藏-渐显；
 * 其余情况立即标记可见，并附 1500ms 兜底定时器防止快速滚动导致永久隐藏。
 */
import { onBeforeUnmount, onMounted, type Ref } from 'vue'

const OBSERVER_THRESHOLD = 0.12
const OBSERVER_ROOT_MARGIN = '0px 0px -32px 0px'
const REVEAL_FALLBACK_DELAY_MS = 1500

export function isMotionReduced(): boolean {
  if (typeof document !== 'undefined' && document.documentElement.dataset.motion === 'off') {
    return true
  }
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  }
  return false
}

export function useScrollReveal(rootRef: Ref<HTMLElement | null>): { revealAll: () => void } {
  let observer: IntersectionObserver | null = null
  let fallbackTimer: number | null = null

  function clearFallbackTimer() {
    if (fallbackTimer === null) return
    window.clearTimeout(fallbackTimer)
    fallbackTimer = null
  }

  function revealElement(el: HTMLElement) {
    el.dataset.revealed = 'true'
  }

  function revealAll() {
    clearFallbackTimer()
    const root = rootRef.value
    if (!root) return
    const elements = root.querySelectorAll<HTMLElement>('[data-reveal]')
    for (const el of elements) {
      revealElement(el)
      observer?.unobserve(el)
    }
  }

  onMounted(() => {
    const root = rootRef.value
    if (!root) return
    const elements = Array.from(root.querySelectorAll<HTMLElement>('[data-reveal]'))
    if (elements.length === 0) return

    if (isMotionReduced() || typeof IntersectionObserver === 'undefined') {
      for (const el of elements) revealElement(el)
      return
    }

    root.dataset.revealReady = 'true'
    observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue
          revealElement(entry.target as HTMLElement)
          observer?.unobserve(entry.target)
        }
      },
      {
        threshold: OBSERVER_THRESHOLD,
        rootMargin: OBSERVER_ROOT_MARGIN,
      },
    )

    let pendingCount = 0
    for (const el of elements) {
      const rect = el.getBoundingClientRect()
      // jsdom 的 getBoundingClientRect() 全为 0，须同时满足非零高度才判定为已在首屏
      if (rect.height > 0 && rect.top < window.innerHeight) {
        revealElement(el)
      } else {
        observer.observe(el)
        pendingCount += 1
      }
    }

    if (pendingCount > 0) {
      fallbackTimer = window.setTimeout(revealAll, REVEAL_FALLBACK_DELAY_MS)
    }
  })

  onBeforeUnmount(() => {
    clearFallbackTimer()
    observer?.disconnect()
    observer = null
  })

  return { revealAll }
}
