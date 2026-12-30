/**
 * HTTP 单实例（规范 5.2）
 *
 * - base：VITE_API_BASE_URL || '/api'（dev 走 Vite proxy，prod 同源/网关）
 * - fetch 实现，全仓库唯一 HTTP 通路；SSE 见 utils/sse.ts（共用 token 与刷新）
 * - {code,msg,data} 信封解包；40100/40101/HTTP 401 → 单飞刷新队列（并发复用同一 Promise）
 *   → 刷新成功后重放原请求（修复旧版刷新后丢请求缺陷）；失败则清令牌并广播登出
 * - createHttpClient 工厂注入 fetch/token 依赖，供单元测试
 */
import {
  clearTokens,
  getAccessToken,
  getRefreshToken,
  setTokens,
  normalizeRefreshToken,
} from './token'

/** 业务错误：信封 code !== 200 */
export class ApiClientError extends Error {
  constructor(
    public code: number,
    message: string,
    public status?: number,
    public data?: unknown,
  ) {
    super(message)
    this.name = 'ApiClientError'
  }
}

interface Envelope<T> {
  code: number
  msg?: string
  data?: T
}

export interface TokenStore {
  getAccessToken(): string | null
  getRefreshToken(): string | null
  setTokens(pair: { access_token: string; refresh_token: string; userId: number }): void
  clearTokens(): void
}

export interface HttpClientDeps {
  baseUrl: string
  fetchImpl: typeof fetch
  tokenStore: TokenStore
  /** 登录态失效回调（默认由 runAuthExpiredHook 处理） */
  onAuthExpired?: () => void
}

export interface RequestOptions {
  body?: unknown
  signal?: AbortSignal
  /** 查询参数 */
  params?: Record<string, string | number | boolean | undefined | null>
  /** 内部：刷新后重放标记，防止无限循环 */
  retried?: boolean
  /** 超时（毫秒），默认 15000；传 0 关闭。原来 fetch 无超时导致请求挂起、UI 永久转圈 */
  timeoutMs?: number
  /** 内部：GET 超时/网络错误自动重试（仅一次）标记 */
  timeoutRetried?: boolean
  /** 响应体类型：'blob' 用于文件下载（跳过信封解包，仍复用 401 刷新） */
  responseType?: 'json' | 'blob'
}

export interface HttpClient {
  request<T>(method: string, path: string, options?: RequestOptions): Promise<T>
  get<T>(path: string, options?: RequestOptions): Promise<T>
  post<T>(path: string, body?: unknown, options?: RequestOptions): Promise<T>
  put<T>(path: string, body?: unknown, options?: RequestOptions): Promise<T>
  delete<T>(path: string, options?: RequestOptions): Promise<T>
  /** 单飞刷新（SSE 与外部复用）；staleAccessToken 为发起请求时用的旧令牌，已被他人刷新时直接短路成功 */
  refreshOnce(staleAccessToken?: string): Promise<boolean>
}

/** 业务错误：请求超时（fetch 无原生超时，这里统一默认 15s 中止，避免按钮永久转圈） */
export const CODE_TIMEOUT = 50401

function buildUrl(baseUrl: string, path: string, params?: RequestOptions['params']) {
  let url = `${baseUrl}${path.startsWith('/') ? path : `/${path}`}`
  if (params) {
    const qs = new URLSearchParams()
    for (const [key, value] of Object.entries(params)) {
      if (value !== undefined && value !== null) qs.append(key, String(value))
    }
    const query = qs.toString()
    if (query) url += `?${query}`
  }
  return url
}

async function parseEnvelope<T>(res: Response): Promise<Envelope<T> | null> {
  if (res.status === 204) return null
  const text = await res.text()
  if (!text) return null
  try {
    return JSON.parse(text) as Envelope<T>
  } catch {
    // 非 JSON 响应（网关错误页等）包装成系统错误；403 纯文本多为跨域拒绝，明示真实语义（DEF-02）
    if (res.status === 403) {
      return { code: 50000, msg: '跨域或来源被拒（HTTP 403）：请检查前端地址与后端 CORS 配置' }
    }
    return { code: 50000, msg: `响应解析失败（HTTP ${res.status}）` }
  }
}

export function createHttpClient(deps: HttpClientDeps): HttpClient {
  /** 单飞刷新队列：并发请求复用同一 Promise */
  let refreshing: Promise<boolean> | null = null

  /** Web Locks 锁名：跨标签串行化刷新，避免多标签同时轮换把彼此的令牌作废 */
  const REFRESH_LOCK = 'novel-token-refresh'

  interface RefreshAttempt {
    ok: boolean
    /** 网络异常/5xx 等瞬时失败可重试；业务码拒绝（40100 等）为确定性失败不重试 */
    transient: boolean
  }

  async function doRefreshAttempt(): Promise<RefreshAttempt> {
    const refreshToken = deps.tokenStore.getRefreshToken()
    if (!refreshToken) return { ok: false, transient: false }
    let res: Response
    try {
      res = await deps.fetchImpl(buildUrl(deps.baseUrl, '/user/refresh-token'), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken }),
      })
    } catch {
      return { ok: false, transient: true }
    }
    if (res.status >= 500) return { ok: false, transient: true }
    const body = await parseEnvelope<{ access_token: string; refresh_token: string; userId: string | number }>(res)
    if (!res.ok || !body || body.code !== 200 || !body.data?.access_token) {
      return { ok: false, transient: false }
    }
    deps.tokenStore.setTokens({
      access_token: body.data.access_token,
      refresh_token: normalizeRefreshToken(body.data.refresh_token),
      userId: Number(body.data.userId),
    })
    return { ok: true, transient: false }
  }

  async function doRefresh(): Promise<boolean> {
    let attempt = await doRefreshAttempt()
    if (!attempt.ok && attempt.transient) {
      await new Promise((resolve) => setTimeout(resolve, 300))
      attempt = await doRefreshAttempt()
    }
    return attempt.ok
  }

  function refreshOnce(staleAccessToken?: string): Promise<boolean> {
    if (!refreshing) {
      refreshing = (async (): Promise<boolean> => {
        const run = async (): Promise<boolean> => {
          // 等锁/等单飞期间可能已被别的标签刷新成功：手里的旧令牌已过期就直接成功，不再轮换
          if (staleAccessToken && deps.tokenStore.getAccessToken() !== staleAccessToken) {
            return true
          }
          return doRefresh()
        }
        const locks = typeof navigator !== 'undefined'
          ? (navigator as unknown as { locks?: { request: (name: string, cb: () => Promise<boolean>) => Promise<boolean> } }).locks
          : undefined
        if (locks) return locks.request(REFRESH_LOCK, run)
        return run()
      })().finally(() => {
        refreshing = null
      })
    }
    return refreshing
  }

  /** 仅当令牌仍是发起请求时的那把旧令牌才清（别的标签已刷新的新令牌不能被误清） */
  function clearTokensIfUnchanged(refreshAtStart: string | null) {
    if (deps.tokenStore.getRefreshToken() === refreshAtStart) {
      deps.tokenStore.clearTokens()
    }
  }

  async function rawRequest(
    method: string,
    path: string,
    options: RequestOptions,
    token: string | null,
    onTimeout: () => void,
  ): Promise<Response> {
    const isForm = typeof FormData !== 'undefined' && options.body instanceof FormData
    const headers: Record<string, string> = {}
    if (options.body !== undefined && !isForm) headers['Content-Type'] = 'application/json'
    if (token) headers.Authorization = `Bearer ${token}`
    const timeoutMs = options.timeoutMs ?? 15000
    let signal = options.signal
    let timer: ReturnType<typeof setTimeout> | undefined
    if (timeoutMs > 0) {
      const controller = new AbortController()
      timer = setTimeout(() => {
        onTimeout()
        controller.abort()
      }, timeoutMs)
      // 合并调用方 signal：任一触发即中止
      if (signal) {
        if (signal.aborted) controller.abort()
        else signal.addEventListener('abort', () => controller.abort(), { once: true })
      }
      signal = controller.signal
    }
    try {
      return await deps.fetchImpl(buildUrl(deps.baseUrl, path, options.params), {
        method,
        headers,
        body:
          options.body === undefined
            ? undefined
            : isForm
              ? (options.body as FormData)
              : JSON.stringify(options.body),
        signal,
      })
    } finally {
      if (timer !== undefined) clearTimeout(timer)
    }
  }

  async function request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
    const token = deps.tokenStore.getAccessToken()
    const refreshAtStart = deps.tokenStore.getRefreshToken()
    let timedOut = false
    let res: Response
    try {
      res = await rawRequest(method, path, options, token, () => {
        timedOut = true
      })
    } catch (err) {
      // GET 幂等：超时/网络中断自动重试一次（POST 等写操作不重试，避免重复提交）
      if (
        method === 'GET' && !options.timeoutRetried
        && (timedOut || !(err instanceof DOMException))
      ) {
        return request<T>(method, path, { ...options, timeoutRetried: true })
      }
      if (timedOut) {
        throw new ApiClientError(CODE_TIMEOUT, `请求超时，请稍后重试：${path}`, 504)
      }
      throw err
    }

    // 文件下载：无 JSON 信封，但仍需 Bearer 与 401 单飞刷新/重放
    if (options.responseType === 'blob') {
      if (res.status === 401) {
        if (!options.retried && (await refreshOnce(token ?? undefined))) {
          return request<T>(method, path, { ...options, retried: true })
        }
        clearTokensIfUnchanged(refreshAtStart)
        if (!deps.tokenStore.getAccessToken()) {
          deps.onAuthExpired?.()
        }
        throw new ApiClientError(40100, '登录已过期，请重新登录', res.status)
      }
      if (!res.ok) {
        throw new ApiClientError(res.status >= 500 ? 50000 : 40000, `下载失败（HTTP ${res.status}）`, res.status)
      }
      return (await res.blob()) as T
    }

    const payload = await parseEnvelope<T>(res)

    // 登录态失效：HTTP 401 或业务码 40100（未登录）/ 40101（无权限，网关令牌过期场景）
    const authExpired =
      res.status === 401 || payload?.code === 40100 || payload?.code === 40101

    if (authExpired) {
      if (!options.retried) {
        const refreshed = await refreshOnce(token ?? undefined)
        if (refreshed) {
          // 重放原请求（仅一次）
          return request<T>(method, path, { ...options, retried: true })
        }
      }
      // 刷新失败或重放仍失效：清令牌（别的标签已刷新的新令牌除外）并广播登出
      clearTokensIfUnchanged(refreshAtStart)
      if (!deps.tokenStore.getAccessToken()) {
        deps.onAuthExpired?.()
      }
      throw new ApiClientError(40100, '登录已过期，请重新登录', res.status)
    }

    if (!res.ok && !payload) {
      throw new ApiClientError(50000, `服务异常（HTTP ${res.status}）`, res.status)
    }
    if (!payload) return undefined as T
    if (payload.code !== 200) {
      throw new ApiClientError(payload.code, payload.msg || '请求失败', res.status, payload.data)
    }
    return payload.data as T
  }

  return {
    request,
    get: <T>(path: string, options?: RequestOptions) => request<T>('GET', path, options),
    post: <T>(path: string, body?: unknown, options?: RequestOptions) =>
      request<T>('POST', path, { ...options, body }),
    put: <T>(path: string, body?: unknown, options?: RequestOptions) =>
      request<T>('PUT', path, { ...options, body }),
    delete: <T>(path: string, options?: RequestOptions) => request<T>('DELETE', path, options),
    refreshOnce,
  }
}

/** 登录态失效广播：router/main 监听后跳登录页（保留来源） */
export const AUTH_EXPIRED_EVENT = 'novel:auth-expired'

function defaultAuthExpiredHook() {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))
  }
}

/** 全站单例 */
export const http = createHttpClient({
  baseUrl: (import.meta.env.VITE_API_BASE_URL as string | undefined) || '/api',
  fetchImpl: (input, init) => fetch(input, init),
  tokenStore: {
    getAccessToken,
    getRefreshToken,
    setTokens,
    clearTokens,
  },
  onAuthExpired: defaultAuthExpiredHook,
})
