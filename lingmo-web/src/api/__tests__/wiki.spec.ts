import { describe, expect, it, vi } from 'vitest'

const http = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() }))
vi.mock('@/utils/http', () => ({ http }))

import * as api from '../wiki'

describe('wiki API 路径', () => {
  it('列表/详情/依据走 /wiki 且状态过滤透传', async () => {
    http.get.mockResolvedValue([])
    await api.listWikiPages(14, { entityType: 'LOCATION', status: 'CANON' })
    expect(http.get).toHaveBeenCalledWith('/wiki/14/pages', {
      params: { entityType: 'LOCATION', status: 'CANON' },
    })
    await api.listWikiAnchors(5)
    expect(http.get).toHaveBeenCalledWith('/wiki/page/5/anchors')
  })

  it('别名全量覆盖与图谱参数', async () => {
    http.put.mockResolvedValue({ applied: ['青云'], skipped: [] })
    await api.replaceWikiAliases(5, ['青云'])
    expect(http.put).toHaveBeenCalledWith('/wiki/page/5/aliases', { aliases: ['青云'] })

    http.get.mockResolvedValue({ nodes: [], edges: [] })
    await api.getWikiGraph(14, { includeDraft: true })
    expect(http.get).toHaveBeenCalledWith('/wiki/14/graph', { params: { includeDraft: true } })
  })

  it('新建/删除页路径', async () => {
    http.post.mockResolvedValue({ id: 7 })
    await api.createWikiPage(14, { entityType: 'LOCATION', title: '青云山' })
    expect(http.post).toHaveBeenCalledWith('/wiki/14/page', {
      entityType: 'LOCATION', entityKey: undefined, title: '青云山', canonical: undefined, aliases: undefined,
    })
    await api.deleteWikiPage(7)
    expect(http.delete).toHaveBeenCalledWith('/wiki/page/7')
  })
})
