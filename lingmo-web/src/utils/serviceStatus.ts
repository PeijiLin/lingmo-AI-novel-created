/** 区分“后端还没起来/代理 500”与真正的业务错误，供页面决定重试还是报错。 */
import { ApiClientError } from './http'

export function isServiceUnavailable(err: unknown): boolean {
  if (err instanceof TypeError) return true // fetch 直接失败（网络/未启动）
  if (err instanceof ApiClientError) {
    if (err.status != null && err.status >= 500) return true
    return err.code === 50000
  }
  if (err instanceof Error) {
    const message = err.message.toLowerCase()
    return (
      message.includes('failed to fetch') ||
      message.includes('network error') ||
      message.includes('服务异常（http 5')
    )
  }
  return false
}
