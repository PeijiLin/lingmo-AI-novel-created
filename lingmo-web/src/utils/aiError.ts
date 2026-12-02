/**
 * 把后端 / AI 网关的英文报错转成可操作的中文提示。
 * 识别不了时返回 undefined，由调用方保留原始错误文本。
 */
export function explainAiError(err: unknown): string | undefined {
  const raw = err instanceof Error ? err.message : String(err ?? '')
  if (!raw) return undefined
  const lower = raw.toLowerCase()

  if (
    lower.includes('invalid_api_key') ||
    lower.includes('incorrect api key') ||
    lower.includes('api key') ||
    lower.includes('401')
  ) {
    return 'AI 服务暂时不可用，请稍后重试；若持续失败请联系管理员'
  }
  if (lower.includes('429') || lower.includes('rate limit') || lower.includes('quota')) {
    return 'AI 服务额度不足或请求过于频繁，请稍后重试'
  }
  if (lower.includes('timeout') || lower.includes('timed out')) {
    return 'AI 服务响应超时，请稍后重试'
  }
  if (
    lower.includes('econnrefused') ||
    lower.includes('connection') ||
    lower.includes('network')
  ) {
    return '无法连接 AI 服务，请检查网络与 base-url 配置'
  }
  return undefined
}

/**
 * 管道 SSE 的错误可能已经是中文（如“流式响应空闲超时（90000ms 无数据）”），
 * 也可能来自 AI 网关英文报错。统一转成可执行的中文提示，识别不了则原样保留。
 */
export function explainPipelineError(err: unknown): string {
  const raw = err instanceof Error ? err.message : String(err ?? '')
  if (!raw) return raw
  if (raw.includes('空闲超时') || raw.includes('无数据')) {
    return 'AI 长时间未返回内容（可能被限流），草稿已保留，请稍后重试'
  }
  if (raw.includes('预算') || raw.includes('降级')) {
    return '本次生成发生预算或链路降级，内容可能不完整，请复核后重试'
  }
  return explainAiError(raw) ?? raw
}
