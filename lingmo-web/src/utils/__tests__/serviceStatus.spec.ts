import { describe, expect, it } from 'vitest'
import { ApiClientError } from '../http'
import { isServiceUnavailable } from '../serviceStatus'

describe('isServiceUnavailable 服务连接态识别', () => {
  it('fetch 直接失败视为连接中', () => {
    expect(isServiceUnavailable(new TypeError('Failed to fetch'))).toBe(true)
  })

  it('Vite 代理的 500 视为连接中', () => {
    expect(isServiceUnavailable(new ApiClientError(50000, '服务异常（HTTP 500）', 500))).toBe(true)
  })

  it('业务 4xx 不是连接问题', () => {
    expect(isServiceUnavailable(new ApiClientError(40000, '参数错误', 400))).toBe(false)
  })

  it('普通业务错误不是连接问题', () => {
    expect(isServiceUnavailable(new Error('书名不能为空'))).toBe(false)
  })
})
