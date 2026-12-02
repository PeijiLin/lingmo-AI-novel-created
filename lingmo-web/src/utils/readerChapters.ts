/**
 * 阅读页章节展示名：章号只出现一次。
 *
 * 数据层 chapterName 可能是「第1章 雨夜来信」「雨夜来信」，也可能残留双重编号
 * 「第1章 第1章 雨夜来信」。这里统一成单编号展示；
 * 章名里的编号与 chapterNum 不一致时保留原题（作者有意为之）。
 */

const CHAPTER_NO_PREFIX = /^(第[一二三四五六七八九十百千零〇两0-9]+[章节回卷])[　\s．.、:：·-]*(.*)$/
const DIGITS: Record<string, number> = {
  零: 0, 〇: 0, 一: 1, 二: 2, 三: 3, 四: 4, 五: 5, 六: 6, 七: 7, 八: 8, 九: 9,
}

/** 解析「第N章」前缀里的 N（阿拉伯数字或常见中文数字），解析不了返回 null */
export function parseChapterNumber(prefix: string): number | null {
  const m = prefix.match(/^第(.+?)[章节回卷]$/)
  if (!m) return null
  const body = m[1]
  if (/^\d+$/.test(body)) return Number(body)
  if (body === '两') return 2
  if (body === '十') return 10
  if (body === '百') return 100
  if (body === '千') return 1000
  if (body.length === 1) return DIGITS[body] ?? null
  let total = 0
  let current = 0
  for (const ch of body) {
    if (DIGITS[ch] != null) {
      current = DIGITS[ch]
    } else if (ch === '十') {
      total += (current || 1) * 10
      current = 0
    } else if (ch === '百') {
      total += (current || 1) * 100
      current = 0
    } else if (ch === '千') {
      total += (current || 1) * 1000
      current = 0
    } else {
      return null
    }
  }
  total += current
  return total > 0 ? total : null
}

/** 阅读侧展示名：编号只拼一次；无编号时按 chapterNum 补一个 */
export function chapterLabel(
  name: string | null | undefined,
  chapterNum: number | null | undefined,
): string {
  const raw = (name ?? '').trim()
  if (!raw) return chapterNum != null ? `第${chapterNum}章` : ''
  const m = raw.match(CHAPTER_NO_PREFIX)
  if (!m) return chapterNum != null ? `第${chapterNum}章 ${raw}` : raw

  const prefixNo = parseChapterNumber(m[1])
  // 章名编号与章号冲突（如章名“第三章”但 chapterNum=1）：尊重作者原题
  if (chapterNum != null && prefixNo != null && prefixNo !== chapterNum) return raw

  let rest = m[2].trim()
  // 剥掉数据里可能残留的第二个连续编号前缀（“第1章 第1章 雨夜”）
  const second = rest.match(CHAPTER_NO_PREFIX)
  if (second) {
    const secondNo = parseChapterNumber(second[1])
    const expected = chapterNum ?? prefixNo
    if (secondNo == null || secondNo === expected) rest = second[2].trim()
  }
  if (!rest) return m[1]
  return `${m[1]} ${rest}`
}
