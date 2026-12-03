import { classifyAiError } from '@/utils/aiError'

/**
 * 正典初始化同时调用 Chat 与 Embedding；后端原始报错是带 JSON 的英文串，
 * 直接弹给用户会暴露网关细节。统一走错误分类，并补一句依赖提示。
 */
export function wikiBootstrapErrorMessage(err: unknown): string {
  const classified = classifyAiError(err)
  if (classified.code === 'unknown') {
    return classified.message || '初始化失败，请稍后重试'
  }
  return `${classified.message}；初始化设定页需要 Embedding 服务，请检查服务配置后重试`
}
