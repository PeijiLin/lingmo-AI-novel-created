import { describe, expect, it } from 'vitest'
import { explainAiError, explainPipelineError } from '../aiError'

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
