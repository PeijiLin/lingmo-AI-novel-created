import { describe, expect, it } from 'vitest'
import { classifyAiError, explainAiError, explainPipelineError } from '../aiError'

describe('explainAiError 对外文案', () => {
  it('API Key 错误不向用户暴露后端配置文件名', () => {
    const message = explainAiError(new Error('Invalid API key provided'))
    expect(message).toBeDefined()
    expect(message).not.toContain('application-dev.yml')
    expect(message).not.toContain('Embedding API Key')
  })

  it('API Key 错误给出可执行的下一步', () => {
    const message = explainAiError(new Error('401 Unauthorized: incorrect api key'))
    expect(message).toContain('稍后重试')
    expect(message).toContain('管理员')
  })
})

describe('explainPipelineError 管道错误文案', () => {
  it('流式空闲超时给出中文行动指引并说明草稿保留', () => {
    const message = explainPipelineError('流式响应空闲超时（90000ms 无数据）')
    expect(message).toContain('稍后重试')
    expect(message).toContain('草稿已保留')
    expect(message).not.toContain('90000ms')
  })

  it('识别不了的错误保留原文', () => {
    expect(explainPipelineError('未知错误 XYZ')).toBe('未知错误 XYZ')
  })
})

describe('classifyAiError 错误分类（恢复路径决策）', () => {
  it('限流/额度类给出建议等待时长', () => {
    const cls = classifyAiError('429 Too Many Requests')
    expect(cls.code).toBe('rate_limited')
    expect(cls.waitSec).toBeGreaterThan(0)
  })

  it('已翻译过的中文限流文案也能分类（幂等）', () => {
    const explained = explainPipelineError('429 Too Many Requests')
    expect(classifyAiError(explained).code).toBe('rate_limited')
  })

  it('超时类区分空闲超时与普通超时，均带等待建议', () => {
    expect(classifyAiError('流式响应空闲超时（90000ms 无数据）').code).toBe('timeout')
    expect(classifyAiError('request timed out').code).toBe('timeout')
    expect(classifyAiError('request timed out').waitSec).toBeGreaterThan(0)
  })

  it('降级/预算与鉴权类不带等待建议', () => {
    expect(classifyAiError('本次生成发生预算或链路降级').code).toBe('degraded')
    expect(classifyAiError('本次生成发生预算或链路降级').waitSec).toBeUndefined()
    expect(classifyAiError('Invalid API key').code).toBe('auth')
  })

  it('未知错误保留原文并标记 unknown', () => {
    const cls = classifyAiError('未知错误 XYZ')
    expect(cls.code).toBe('unknown')
    expect(cls.message).toBe('未知错误 XYZ')
  })
})
