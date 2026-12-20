/**
 * 章节创作台版本对照：按段落做 LCS diff，产出可渲染的行序列与增删统计。
 *
 * 段落以换行切分并去掉空白行（与稿纸纯文本口径一致）；同一段内的细微修改
 * 表现为「删一段 + 加一段」，保持实现确定、可测，不做字符级对齐。
 */

export type DiffKind = 'same' | 'add' | 'remove'

export interface DiffLine {
  kind: DiffKind
  text: string
}

function split(text: string | null | undefined): string[] {
  return (text ?? '')
    .split(/\n+/)
    .map((line) => line.trim())
    .filter((line) => line.length > 0)
}

export function diffParagraphs(left: string | null | undefined, right: string | null | undefined): DiffLine[] {
  const a = split(left)
  const b = split(right)
  // dp[i][j] = a[i..] 与 b[j..] 的最长公共子序列长度
  const dp: number[][] = Array.from({ length: a.length + 1 }, () => new Array<number>(b.length + 1).fill(0))
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1])
    }
  }
  const lines: DiffLine[] = []
  let i = 0
  let j = 0
  while (i < a.length && j < b.length) {
    if (a[i] === b[j]) {
      lines.push({ kind: 'same', text: a[i] })
      i++
      j++
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      lines.push({ kind: 'remove', text: a[i] })
      i++
    } else {
      lines.push({ kind: 'add', text: b[j] })
      j++
    }
  }
  while (i < a.length) lines.push({ kind: 'remove', text: a[i++] })
  while (j < b.length) lines.push({ kind: 'add', text: b[j++] })
  return lines
}

export function diffStats(lines: DiffLine[]): {
  added: number
  removed: number
  addedLines: number
  removedLines: number
} {
  let added = 0
  let removed = 0
  let addedLines = 0
  let removedLines = 0
  for (const line of lines) {
    if (line.kind === 'add') {
      added += line.text.length
      addedLines++
    } else if (line.kind === 'remove') {
      removed += line.text.length
      removedLines++
    }
  }
  return { added, removed, addedLines, removedLines }
}
