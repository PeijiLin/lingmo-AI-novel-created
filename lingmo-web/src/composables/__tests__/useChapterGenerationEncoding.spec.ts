import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { SseEvent } from '@/utils/sse'

const script = vi.hoisted(() => ({ events: [] as SseEvent[] }))
vi.mock('@/api/pipeline', () => ({
  runPipeline: async (_request: unknown, onEvent: (event: SseEvent) => void) => {
    for (const event of script.events) onEvent(event)
  },
  queryTaskOutline: vi.fn().mockResolvedValue(null),
}))

import { useChapterGeneration } from '../useChapterGeneration'
import { ENCODING_ERROR_MESSAGE } from '@/utils/textEncoding'

describe('useChapterGeneration · 乱码生成拦截', () => {
  beforeEach(() => { script.events = [] })

  it('乱码预览不得进入可采纳草稿', async () => {
    script.events = [{ type: 'content', text: '\uFFFD˼·\uFFFD'.repeat(12) }]
    const gen = useChapterGeneration()

    await expect(gen.generate({ bookId: 1, userInput: '续写' }, '第1章')).rejects.toThrow(ENCODING_ERROR_MESSAGE)
    expect(gen.state.error).toBe(ENCODING_ERROR_MESSAGE)
  })
})
