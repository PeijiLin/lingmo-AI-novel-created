/**
 * 把后端 / AI 网关的英文报错（或已翻译的中文报错）转成带类别的可执行提示。
 *
 * 分类供前端决定恢复路径（等待 / 降级 FAST / 联系管理员）；
 * 文案层不出现技术细节（URL、ms 数、配置文件名）。
 */

export type AiErrorCode = 'rate_limited' | 'timeout' | 'auth' | 'unavailable' | 'degraded' | 'unknown'

export interface AiErrorClass {
  code: AiErrorCode
  message: string
  /** 建议等待秒数（限流/超时类） */
  waitSec?: number
}

export function classifyAiError(err: unknown): AiErrorClass {
  const raw = err instanceof Error ? err.message : String(err ?? '')
  const lower = raw.toLowerCase()
  if (!raw) {
    return { code: 'unknown', message: '未知错误' }
  }

  if (
    lower.includes('429') ||
    lower.includes('rate limit') ||
    lower.includes('quota') ||
    raw.includes('额度') ||
    raw.includes('频繁')
  ) {
    return { code: 'rate_limited', message: 'AI 服务额度不足或请求过于频繁，请稍后重试', waitSec: 60 }
  }

  if (raw.includes('空闲超时') || raw.includes('无数据') || raw.includes('长时间未返回')) {
    return {
      code: 'timeout',
      message: 'AI 长时间未返回内容（可能被限流），草稿已保留，请稍后重试',
      waitSec: 30,
    }
  }
  if (lower.includes('timeout') || lower.includes('timed out') || raw.includes('超时')) {
    return { code: 'timeout', message: 'AI 响应超时，草稿已保留，请稍后重试', waitSec: 30 }
  }

  if (raw.includes('预算') || raw.includes('降级')) {
    return { code: 'degraded', message: '本次生成发生预算或链路降级，内容可能不完整，请复核后重试' }
  }

  if (
    lower.includes('invalid_api_key') ||
    lower.includes('incorrect api key') ||
    lower.includes('api key') ||
    lower.includes('401') ||
    raw.includes('未配置')
  ) {
    return { code: 'auth', message: 'AI 服务暂时不可用，请稍后重试；若持续失败请联系管理员' }
  }

  if (
    lower.includes('econnrefused') ||
    lower.includes('connection') ||
    lower.includes('network') ||
    raw.includes('无法连接')
  ) {
    return { code: 'unavailable', message: '无法连接 AI 服务，请稍后重试' }
  }

  return { code: 'unknown', message: raw }
}

/** 旧契约保留：识别不了返回 undefined，由调用方回退原始文本。 */
export function explainAiError(err: unknown): string | undefined {
  const cls = classifyAiError(err)
  return cls.code === 'unknown' ? undefined : cls.message
}

/**
 * 管道 SSE 的错误可能已经是中文（如“流式响应空闲超时（90000ms 无数据）”），
 * 也可能来自 AI 网关英文报错。统一转成可执行的中文提示，识别不了则原样保留。
 */
export function explainPipelineError(err: unknown): string {
  const cls = classifyAiError(err)
  if (cls.code === 'unknown') {
    return cls.message
  }
  return cls.waitSec ? `${cls.message}（建议等待约 ${cls.waitSec} 秒）` : cls.message
}
