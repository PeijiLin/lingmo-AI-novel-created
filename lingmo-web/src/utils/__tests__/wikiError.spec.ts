import { describe, expect, it } from 'vitest'
import { wikiBootstrapErrorMessage } from '../wikiError'

describe('wikiBootstrapErrorMessage', () => {
  it('turns a raw embeddings 401 into an actionable Chinese hint', () => {
    const raw = 'HTTP 401 - {"error":{"message":"Incorrect API key provided. For details, see: https://help.aliyun.com"}}'
    const message = wikiBootstrapErrorMessage(new Error(raw))
    expect(message).toContain('AI 服务暂时不可用')
    expect(message).not.toContain('Incorrect API key')
    expect(message).not.toContain('{')
  })

  it('keeps unknown errors readable', () => {
    expect(wikiBootstrapErrorMessage(new Error('网络被断开'))).toContain('网络被断开')
  })
})
