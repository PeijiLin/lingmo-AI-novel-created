import { describe, expect, it, vi } from 'vitest'
import { listWorldEvents } from '../world'

describe('world api', () => {
  it('请求 /world/{bookId}/events', async () => {
    const http = await import('@/utils/http')
    const get = vi.spyOn(http.http, 'get').mockResolvedValue([])
    await listWorldEvents(2)
    expect(get).toHaveBeenCalledWith('/world/2/events')
    get.mockRestore()
  })
})
