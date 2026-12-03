/**
 * 生成内容编码校验。
 *
 * 上游网关偶发返回被错误字符集解码的正文（UTF-8 字节按 GBK 读，或反过来），
 * 落库前是一串 U+FFFD 替换符。这类文本无法被作者修复，必须在采纳前拦下。
 */
export function isMojibakeText(text: string | null | undefined): boolean {
  if (!text || text.length < 8) return false
  const replacements = (text.match(/\uFFFD/g) ?? []).length
  if (replacements === 0) return false
  return replacements / text.length > 0.01
}

/** 供 UI 统一展示的生成失败文案。 */
export const ENCODING_ERROR_MESSAGE = '生成内容编码异常，请重新生成'
