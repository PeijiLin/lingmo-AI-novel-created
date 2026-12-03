import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { SseEvent } from '@/utils/sse'

const script = vi.hoisted(() => ({ events: [] as SseEvent[] }))
const api = vi.hoisted(() => ({
  submitAsyncPipeline: vi.fn(), queryCreationTask: vi.fn(), queryFinalDraft: vi.fn(),
}))

vi.mock('@/api/pipeline', () => ({
  runPipeline: async (_request: unknown, onEvent: (event: SseEvent) => void) => {
    for (const event of script.events) onEvent(event)
  },
  ...api,
}))

import { useAiCreation } from '../useAiCreation'
import { ENCODING_ERROR_MESSAGE } from '@/utils/textEncoding'

const garbled = '\uFFFD˼·\uFFFD'.repeat(12)

describe('useAiCreation · 乱码生成拦截', () => {
  beforeEach(() => {
    script.events = []
    vi.resetAllMocks()
    api.submitAsyncPipeline.mockResolvedValue(7)
    api.queryCreationTask.mockResolvedValue({ status: 'COMPLETED' })
  })

  it('流式正文乱码时不产生可采纳朱批，并抛出可执行的错误', async () => {
    script.events = [{ type: 'content', text: garbled }]
    const ai = useAiCreation()

    await expect(ai.run({
      request: { bookId: 1, userInput: '续写' }, action: '续写', anchorPos: 0, label: '本章末尾',
    })).rejects.toThrow(ENCODING_ERROR_MESSAGE)

    expect(ai.notes.every((note) => note.status !== 'ready')).toBe(true)
    expect(ai.state.error).toBe(ENCODING_ERROR_MESSAGE)
  })

  it('异步终稿乱码时不插入朱批', async () => {
    api.queryFinalDraft.mockResolvedValue({ text: garbled })
    const ai = useAiCreation()

    await ai.run({
      request: { bookId: 1, userInput: '续写' }, action: '续写', anchorPos: 0, label: '本章末尾',
      channel: 'async',
    })

    expect(ai.notes).toHaveLength(0)
    expect(ai.state.error).toBe(ENCODING_ERROR_MESSAGE)
  })
})
