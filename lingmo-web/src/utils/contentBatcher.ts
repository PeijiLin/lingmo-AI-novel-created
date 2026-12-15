import type { SseEvent } from './sse'

/**
 * SSE content 合批器：窗口内多次 content 合为一发再归约，降低全量清洗与布局读写的频次。
 * 非 content 事件穿透前先冲刷缓冲保序（REVISION 的清缓冲语义不被跨批旧文本污染）；
 * dispose 丢弃未发缓冲（中止语义：只保留已呈现部分）。
 */
export interface ContentBatcher {
  push(event: SseEvent): void
  flush(): void
  dispose(): void
}

/** 创建合批器（onEvent 为归约回调；windowMs/maxChars 为合批窗口与字符阈值） */
export function createContentBatcher(
  onEvent: (event: SseEvent) => void,
  options: { windowMs?: number; maxChars?: number } = {},
): ContentBatcher {
  const windowMs = options.windowMs ?? 80
  const maxChars = options.maxChars ?? 256
  let bufferedText = ''
  let timer: ReturnType<typeof setTimeout> | null = null

  /** 立即发出缓冲的合并 content（无缓冲则无操作） */
  const flushContent = () => {
    if (timer !== null) {
      clearTimeout(timer)
      timer = null
    }
    if (bufferedText) {
      const text = bufferedText
      bufferedText = ''
      onEvent({ type: 'content', text })
    }
  }

  /** 未满阈值时启动窗口定时（仅首个缓冲事件启动） */
  const schedule = () => {
    if (timer === null) {
      timer = setTimeout(flushContent, windowMs)
    }
  }

  return {
    push(event) {
      if (event.type !== 'content') {
        flushContent()
        onEvent(event)
        return
      }
      bufferedText += event.text
      if (bufferedText.length >= maxChars) {
        flushContent()
      } else {
        schedule()
      }
    },
    flush: flushContent,
    dispose() {
      if (timer !== null) {
        clearTimeout(timer)
        timer = null
      }
      bufferedText = ''
    },
  }
}
