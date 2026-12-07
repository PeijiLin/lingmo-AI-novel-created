import { describe, expect, it, vi } from 'vitest'
import { fetchAllPages } from '../pagination'

describe('fetchAllPages 分页拉取', () => {
  it('按 total 累计多页直到拉满', async () => {
    const data = [1, 2, 3, 4, 5]
    const fetchPage = vi.fn(async (pageNum: number, pageSize: number) => ({
      records: data.slice((pageNum - 1) * pageSize, pageNum * pageSize),
      total: data.length,
      size: pageSize,
      current: pageNum,
      pages: 3,
    }))
    const all = await fetchAllPages(fetchPage, 2)
    expect(all).toEqual([1, 2, 3, 4, 5])
    expect(fetchPage).toHaveBeenCalledTimes(3)
    expect(fetchPage).toHaveBeenLastCalledWith(3, 2)
  })

  it('空页即停（total 与实际不一致时防死循环）', async () => {
    const fetchPage = vi.fn()
      .mockResolvedValueOnce({ records: [1], total: 99, size: 200, current: 1 })
      .mockResolvedValue({ records: [], total: 99, size: 200, current: 2 })
    await expect(fetchAllPages(fetchPage)).resolves.toEqual([1])
    expect(fetchPage).toHaveBeenCalledTimes(2)
  })

  it('无 total 时单页返回不追拉', async () => {
    const fetchPage = vi.fn(async () => ({ records: [1, 2], total: 0, size: 200, current: 1 }))
    await expect(fetchAllPages(fetchPage)).resolves.toEqual([1, 2])
    expect(fetchPage).toHaveBeenCalledTimes(1)
  })

  it('空集合单次返回', async () => {
    const fetchPage = vi.fn(async () => ({ records: [], total: 0, size: 200, current: 1 }))
    await expect(fetchAllPages(fetchPage)).resolves.toEqual([])
    expect(fetchPage).toHaveBeenCalledTimes(1)
  })
})
