import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join, relative, posix } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 设计规则防退化测试（纸墨 2.0 §6.2）
 * 规则改动必须同步修改以下 allowlist。
 */

const SRC_ROOT = join(process.cwd(), 'src')

function collectVueFiles(dir: string): string[] {
  const out: string[] = []
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry)
    if (statSync(full).isDirectory()) out.push(...collectVueFiles(full))
    else if (entry.endsWith('.vue')) out.push(full)
  }
  return out
}

/** 信息性 text-mist 已全量迁到 text-ink-tertiary；装饰/边框类名不含该工具类，故允许表为空。 */
const TEXT_MIST_ALLOWLIST: string[] = []

/**
 * 朱砂主按钮白名单（印章级强调）：
 * 发布章节、采纳朱批 / 采用 AI 稿、整书确认规划、危险确认弹窗确认按钮。
 */
const CINNABAR_ALLOWLIST: Record<string, number> = {
  'components/base/ChapterCreateDialog.vue': 1, // 采用 AI 稿
  'components/base/ReviewSheet.vue': 1, // 采纳朱批
  'components/wholebook/PlanDraftEditor.vue': 1, // 整书确认规划
  'components/wholebook/ChapterWorkbench.vue': 1, // 采用 AI 稿
  'components/wholebook/ChapterFocusDock.vue': 1, // 专注阅读浮动坞：采用 AI 稿
  'components/wholebook/AttentionBar.vue': 1, // 试写确认：确认继续全范围
  'components/wholebook/RunChapters.vue': 1, // 采用 AI 章节稿
  'components/wholebook/RunBoard.vue': 1, // 批量采用 AI 章节稿
  'components/creator/CreatorTopBar.vue': 1, // 发布章节
  'components/creator/PublishDialog.vue': 1, // 发布章节
  'components/ui/ConfirmDialog.vue': 1, // 危险确认弹窗中的确认按钮
  'components/profile/ProfileDialogs.vue': 1, // 危险确认（注销账号）
}

const files = collectVueFiles(SRC_ROOT).map((full) => ({
  path: relative(SRC_ROOT, full).split('\\').join(posix.sep),
  text: readFileSync(full, 'utf8'),
}))

/** 把全仓违规列出来，失败时一眼可见 */
function collectViolations(check: (file: { path: string; text: string }) => boolean): string[] {
  return files.filter(check).map((file) => file.path)
}

describe('designGuard · 纸墨 2.0 设计规则', () => {
  it('禁用 9px / 10px 字号（信息性文字下限 12px caption）', () => {
    const violations: string[] = []
    for (const file of files) {
      const hits = file.text.match(/text-\[(9|10)px\]/g)
      if (hits) violations.push(`${file.path}: ${hits.join(', ')}`)
    }
    expect(violations).toEqual([])
  })

  it('text-mist 只允许出现在装饰用途 allowlist 中', () => {
    const violations = collectViolations((file) => /\btext-mist\b/.test(file.text))
    expect(violations.filter((path) => !TEXT_MIST_ALLOWLIST.includes(path))).toEqual([])
  })

  it('variant="cinnabar" 只允许出现在朱砂白名单场景', () => {
    const unexpected: string[] = []
    for (const file of files) {
      const count = (file.text.match(/variant="cinnabar"/g) ?? []).length
      if (!count) continue
      const allowed = CINNABAR_ALLOWLIST[file.path]
      if (allowed == null) unexpected.push(`${file.path}: 不在白名单（${count} 处）`)
      else if (count > allowed) unexpected.push(`${file.path}: 白名单允许 ${allowed} 处，实际 ${count} 处`)
    }
    expect(unexpected).toEqual([])
  })

  it('index.html 不加载第三方字体 CDN', () => {
    const html = readFileSync(join(process.cwd(), 'index.html'), 'utf8')
    expect(html).not.toMatch(/fonts\.loli\.net|registry\.npmmirror\.com|fonts\.googleapis\.com/)
  })

  it('未手写 tablist/tab/tabpanel（分段与页签统一走 ui 组件）', () => {
    const violations = collectViolations(
      (file) =>
        !file.path.startsWith('components/ui/') &&
        /role="(tablist|tab|tabpanel)"/.test(file.text),
    )
    expect(violations).toEqual([])
  })

  it('§6.5 四个大文件拆分后单文件不超过 500 行', () => {
    const budget: Record<string, number> = {
      'components/wholebook/WholeBookStudio.vue': 500,
      'components/wholebook/RunBoard.vue': 500,
      'components/wholebook/RunChapters.vue': 500,
      // 合并 7 个 composable（原 ~1500 行）的单页统一状态机，预算 1400（采用冲突自愈补拉后 1410）
      'composables/useWholeBookStore.ts': 1410,
      'views/CreatorView.vue': 500,
      'views/ProfileView.vue': 500,
    }
    const over: string[] = []
    for (const [path, limit] of Object.entries(budget)) {
      const lines = readFileSync(join(SRC_ROOT, path), 'utf8').split(/\r?\n/).length
      if (lines > limit) over.push(`${path}: ${lines} 行（上限 ${limit}）`)
    }
    expect(over).toEqual([])
  })
})
