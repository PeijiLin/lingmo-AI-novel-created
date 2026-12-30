import { describe, expect, it, vi } from 'vitest'
import { ApiClientError, createHttpClient, type HttpClientDeps } from '../http'

/** 构造信封响应 */
function envelope(code: number, data?: unknown, msg?: string, status = 200) {
  return new Response(JSON.stringify({ code, data, msg }), { status })
}

interface TokenStoreState {
  access: string | null
  refresh: string | null
}

function makeDeps(state: TokenStoreState, calls: { url: string; init?: RequestInit }[], opts?: Partial<HttpClientDeps>) {
  const setTokens = vi.fn()
  const clearTokens = vi.fn()
  const onAuthExpired = vi.fn()
  const deps: HttpClientDeps = {
    baseUrl: '/api',
    fetchImpl: async (input, init) => {
      const url = String(input)
      calls.push({ url, init })
      const handler = handlers[callIndex++]
      if (!handler) throw new Error(`unexpected fetch #${callIndex}: ${url}`)
      return handler(url, init)
    },
    tokenStore: {
      getAccessToken: () => state.access,
      getRefreshToken: () => state.refresh,
      setTokens: (pair) => {
        setTokens(pair)
        state.access = pair.access_token
        state.refresh = pair.refresh_token
      },
      clearTokens: () => {
        clearTokens()
        state.access = null
        state.refresh = null
      },
    },
    onAuthExpired,
    ...opts,
  }
  let handlers: ((url: string, init?: RequestInit) => Response | Promise<Response>)[] = []
  let callIndex = 0
  return {
    deps,
    setHandlers(next: ((url: string, init?: RequestInit) => Response | Promise<Response>)[]) {
      handlers = next
      callIndex = 0
    },
    calls,
    setTokens,
    clearTokens,
    onAuthExpired,
  }
}

function bearerOf(call: { init?: RequestInit }) {
  const headers = call.init?.headers as Record<string, string>
  return headers?.Authorization ?? ''
}

describe('createHttpClient 信封解包', () => {
  it('code=200 返回 data', async () => {
    const kit = makeDeps({ access: 't0', refresh: 'r0' }, [])
    kit.setHandlers([() => envelope(200, { value: 42 })])
    const client = createHttpClient(kit.deps)
    await expect(client.get('/demo')).resolves.toEqual({ value: 42 })
  })

  it('业务码非 200 抛 ApiClientError（带 code 与 msg）', async () => {
    const kit = makeDeps({ access: 't0', refresh: 'r0' }, [])
    kit.setHandlers([() => envelope(40400, undefined, '请求数据不存在')])
    const client = createHttpClient(kit.deps)
    const err = (await client.get('/demo').catch((e: unknown) => e)) as ApiClientError
    expect(err).toBeInstanceOf(ApiClientError)
    expect(err.code).toBe(40400)
    expect(err.message).toBe('请求数据不存在')
  })
})

describe('单飞刷新队列（规范 5.2 核心验收）', () => {
  it('并发 401：仅刷新一次，双双重放且成功', async () => {
    const kit = makeDeps({ access: 'old', refresh: 'r1' }, [])
    kit.setHandlers([
      // 请求1 401
      () => envelope(40100, undefined, '未登录', 401),
      // 请求2 401（并发）
      () => envelope(40100, undefined, '未登录', 401),
      // 刷新（两个并发请求复用同一个 Promise，只应命中一次）
      (url) => {
        expect(url.endsWith('/user/refresh-token')).toBe(true)
        return envelope(200, { access_token: 'new', refresh_token: 'r2', userId: 1 })
      },
      // 重放1 成功
      () => envelope(200, { ok: 1 }),
      // 重放2 成功
      () => envelope(200, { ok: 2 }),
    ])
    const client = createHttpClient(kit.deps)

    const [a, b] = await Promise.all([client.get('/data'), client.get('/data')])
    expect(a).toEqual({ ok: 1 })
    expect(b).toEqual({ ok: 2 })

    // 刷新仅一次
    const refreshCalls = kit.calls.filter((c) => c.url.endsWith('/user/refresh-token'))
    expect(refreshCalls).toHaveLength(1)
    // 重放携带新令牌
    const replays = kit.calls.filter((c) => c.url.endsWith('/data') && bearerOf(c) === 'Bearer new')
    expect(replays).toHaveLength(2)
    expect(kit.setTokens).toHaveBeenCalledTimes(1)
    expect(kit.clearTokens).not.toHaveBeenCalled()
  })

  it('业务码 40101（无权限/令牌过期）同样触发单飞刷新', async () => {
    const kit = makeDeps({ access: 'old', refresh: 'r1' }, [])
    kit.setHandlers([
      () => envelope(40101, undefined, '无权限'), // HTTP 200 但业务码失效
      () => envelope(200, { access_token: 'new', refresh_token: 'r2', userId: 1 }),
      () => envelope(200, 'fine'),
    ])
    const client = createHttpClient(kit.deps)
    await expect(client.post('/data', {})).resolves.toBe('fine')
    expect(kit.calls.filter((c) => c.url.endsWith('/user/refresh-token'))).toHaveLength(1)
  })

  it('刷新失败：清令牌、广播登出、抛错', async () => {
    const kit = makeDeps({ access: 'old', refresh: 'bad' }, [])
    kit.setHandlers([
      () => envelope(40100, undefined, '未登录', 401),
      () => envelope(40400, undefined, 'refresh token 不存在'),
    ])
    const client = createHttpClient(kit.deps)
    await expect(client.get('/data')).rejects.toThrow('登录已过期')
    expect(kit.clearTokens).toHaveBeenCalled()
    expect(kit.onAuthExpired).toHaveBeenCalled()
  })

  it('刷新成功但重放仍 401：不再二次刷新（防循环）', async () => {
    const kit = makeDeps({ access: 'old', refresh: 'r1' }, [])
    kit.setHandlers([
      () => envelope(40100, undefined, '未登录', 401),
      () => envelope(200, { access_token: 'new', refresh_token: 'r2', userId: 1 }),
      () => envelope(40100, undefined, '未登录', 401), // 重放仍失败
    ])
    const client = createHttpClient(kit.deps)
    await expect(client.get('/data')).rejects.toThrow('登录已过期')
    expect(kit.calls.filter((c) => c.url.endsWith('/user/refresh-token'))).toHaveLength(1)
  })
})

describe('刷新稳定性（瞬时重试 / 跨标签短路 / 清令牌守卫）', () => {
  it('刷新遇网络瞬时失败重试一次后成功，不登出', async () => {
    const kit = makeDeps({ access: 'old', refresh: 'r1' }, [])
    kit.setHandlers([
      () => envelope(40100, undefined, '未登录', 401),
      () => {
        throw new TypeError('Failed to fetch')
      },
      () => envelope(200, { access_token: 'new', refresh_token: 'r2', userId: 1 }),
      () => envelope(200, { ok: true }),
    ])
    const client = createHttpClient(kit.deps)

    await expect(client.get('/data')).resolves.toEqual({ ok: true })
    expect(kit.calls.filter((c) => c.url.endsWith('/user/refresh-token'))).toHaveLength(2)
    expect(kit.clearTokens).not.toHaveBeenCalled()
  })

  it('令牌已被其他标签刷新时短路返回成功，不再发刷新请求', async () => {
    const kit = makeDeps({ access: 'newer-token', refresh: 'r2' }, [])
    kit.setHandlers([])
    const client = createHttpClient(kit.deps)

    await expect(client.refreshOnce('old-token')).resolves.toBe(true)
    expect(kit.calls).toHaveLength(0)
  })

  it('刷新确定性失败但令牌已被他人更新时不清新令牌且不广播过期', async () => {
    const state = { access: 'old', refresh: 'r1' }
    const kit = makeDeps(state, [])
    kit.setHandlers([
      () => envelope(40100, undefined, '未登录', 401),
      () => {
        // 模拟另一标签在此期间完成刷新并写入新令牌
        state.access = 'newer'
        state.refresh = 'r-newer'
        return envelope(40100, undefined, '未登录')
      },
    ])
    const client = createHttpClient(kit.deps)

    await expect(client.get('/data')).rejects.toThrow('登录已过期')
    expect(kit.clearTokens).not.toHaveBeenCalled()
    expect(kit.onAuthExpired).not.toHaveBeenCalled()
  })

  it('blob 下载 401 刷新失败但令牌已被他人更新时不清新令牌且不广播过期', async () => {
    const state = { access: 'old', refresh: 'r1' }
    const kit = makeDeps(state, [])
    kit.setHandlers([
      () => new Response(null, { status: 401 }),
      () => {
        state.access = 'newer'
        state.refresh = 'r-newer'
        return envelope(40100, undefined, '未登录')
      },
    ])
    const client = createHttpClient(kit.deps)

    await expect(client.get<Blob>('/cost/1/export', { responseType: 'blob' })).rejects.toThrow('登录已过期')
    expect(kit.clearTokens).not.toHaveBeenCalled()
    expect(kit.onAuthExpired).not.toHaveBeenCalled()
  })
})

describe('请求构造', () => {
  it('查询参数拼装 + Bearer 注入', async () => {
    const kit = makeDeps({ access: 't0', refresh: 'r0' }, [])
    kit.setHandlers([() => envelope(200, null)])
    const client = createHttpClient(kit.deps)
    await client.get('/demo', { params: { a: 1, b: 'x', skip: undefined, drop: null } })
    const call = kit.calls[0]
    expect(call.url).toBe('/api/demo?a=1&b=x')
    expect(bearerOf(call)).toBe('Bearer t0')
  })
})

describe('文件下载（responseType: blob）', () => {
  it('返回 Blob，跳过 JSON 信封解包', async () => {
    const kit = makeDeps({ access: 't0', refresh: 'r0' }, [])
    const csv = new Blob(['\ufeff模式,节点'], { type: 'text/csv' })
    kit.setHandlers([() => new Response(csv, { status: 200 })])
    const client = createHttpClient(kit.deps)

    const blob = await client.get<Blob>('/cost/1/export', { responseType: 'blob' })

    // jsdom 与 Node(undici) 的 Blob 互不 instanceof，且 jsdom Blob 没有 arrayBuffer：
    // 断言只依赖跨运行时稳定的特征（构造器名 + size），text 可用时再回读内容。
    expect(blob.constructor.name).toBe('Blob')
    expect(blob.size).toBeGreaterThan(0)
    if (typeof blob.text === 'function') {
      await expect(blob.text()).resolves.toContain('模式')
    }
    expect(bearerOf(kit.calls[0])).toBe('Bearer t0')
  })

  it('HTTP 401 时单飞刷新并携带新令牌重放', async () => {
    const kit = makeDeps({ access: 'old', refresh: 'r1' }, [])
    kit.setHandlers([
      () => new Response(null, { status: 401 }),
      () => envelope(200, { access_token: 'new', refresh_token: 'r2', userId: 1 }),
      () => new Response(new Blob(['ok']), { status: 200 }),
    ])
    const client = createHttpClient(kit.deps)

    const blob = await client.get<Blob>('/cost/1/export', { responseType: 'blob' })

    expect(blob.size).toBeGreaterThan(0)
    expect(kit.calls.filter((c) => c.url.endsWith('/user/refresh-token'))).toHaveLength(1)
    expect(bearerOf(kit.calls[2])).toBe('Bearer new')
  })

  it('非 JSON 的 HTTP 403（跨域拒绝）给出明确语义', async () => {
    // DEF-02：CORS 白名单外的来源会收到纯文本 403「Invalid CORS request」，
    // 不应再展示为含糊的「响应解析失败」
    const kit = makeDeps({ access: 't0', refresh: 'r0' }, [])
    kit.setHandlers([
      () => new Response(new Blob(['Invalid CORS request']), { status: 403 }),
    ])
    const client = createHttpClient(kit.deps)

    const err = await client.get('/book/page').catch((e: unknown) => e)
    expect(err).toBeInstanceOf(ApiClientError)
    expect((err as ApiClientError).message).toContain('跨域或来源被拒')
  })

  it('非 JSON 的其它错误仍走解析失败文案', async () => {
    const kit = makeDeps({ access: 't0', refresh: 'r0' }, [])
    kit.setHandlers([
      () => new Response(new Blob(['<html>bad gateway</html>']), { status: 502 }),
    ])
    const client = createHttpClient(kit.deps)

    const err = await client.get('/book/page').catch((e: unknown) => e)
    expect(err).toBeInstanceOf(ApiClientError)
    expect((err as ApiClientError).message).toContain('响应解析失败（HTTP 502）')
  })
})
