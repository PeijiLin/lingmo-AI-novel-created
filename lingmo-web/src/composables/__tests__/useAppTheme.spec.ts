import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeEach, describe, expect, it, vi } from 'vitest'

describe('useAppTheme · 全局纸墨主题', () => {
  beforeEach(() => {
    vi.resetModules()
    localStorage.clear()
    delete document.documentElement.dataset.theme
  })

  it('默认主题为 paper，且对损坏的 localStorage 值宽容回退', async () => {
    const { APP_THEMES, APP_THEME_STORAGE_KEY, initAppTheme, useAppTheme } = await import(
      '../useAppTheme'
    )

    expect(APP_THEME_STORAGE_KEY).toBe('lingmo:app-theme')
    expect(APP_THEMES.map((t) => [t.value, t.label])).toEqual([
      ['paper', '纸白'],
      ['sepia', '护眼'],
      ['night', '夜墨'],
    ])

    expect(initAppTheme()).toBe('paper')
    expect(document.documentElement.hasAttribute('data-theme')).toBe(false)

    localStorage.setItem(APP_THEME_STORAGE_KEY, 'corrupted-theme-value')
    expect(initAppTheme()).toBe('paper')
    expect(document.documentElement.hasAttribute('data-theme')).toBe(false)

    const { theme } = useAppTheme()
    expect(theme.value).toBe('paper')
  })

  it('initAppTheme 从 localStorage 恢复 sepia / night 到 documentElement', async () => {
    localStorage.setItem('lingmo:app-theme', 'sepia')
    const { initAppTheme, useAppTheme } = await import('../useAppTheme')

    expect(initAppTheme()).toBe('sepia')
    expect(document.documentElement.dataset.theme).toBe('sepia')
    expect(useAppTheme().theme.value).toBe('sepia')
  })

  it("setTheme('night') 写入 data-theme='night' 并持久化到 localStorage", async () => {
    const { APP_THEME_STORAGE_KEY, initAppTheme, useAppTheme } = await import('../useAppTheme')
    initAppTheme()

    const first = useAppTheme()
    const second = useAppTheme()
    first.setTheme('night')

    expect(first.theme.value).toBe('night')
    expect(second.theme.value).toBe('night')
    expect(document.documentElement.dataset.theme).toBe('night')
    expect(localStorage.getItem(APP_THEME_STORAGE_KEY)).toBe('night')
  })

  it("setTheme('paper') 移除 data-theme；cycleTheme 按 paper -> sepia -> night -> paper 循环", async () => {
    const { APP_THEME_STORAGE_KEY, initAppTheme, useAppTheme } = await import('../useAppTheme')
    initAppTheme()
    const { theme, setTheme, cycleTheme } = useAppTheme()

    setTheme('night')
    expect(document.documentElement.dataset.theme).toBe('night')

    setTheme('paper')
    expect(theme.value).toBe('paper')
    expect(document.documentElement.hasAttribute('data-theme')).toBe(false)
    expect(localStorage.getItem(APP_THEME_STORAGE_KEY)).toBe('paper')

    cycleTheme()
    expect(theme.value).toBe('sepia')
    expect(document.documentElement.dataset.theme).toBe('sepia')

    cycleTheme()
    expect(theme.value).toBe('night')
    expect(document.documentElement.dataset.theme).toBe('night')

    cycleTheme()
    expect(theme.value).toBe('paper')
    expect(document.documentElement.hasAttribute('data-theme')).toBe(false)
  })

  it('tokens.css 定义全局 sepia/night 与 .reader-surface[data-theme="paper"] 完整重置块', () => {
    const css = readFileSync(join(process.cwd(), 'src/styles/tokens.css'), 'utf8')

    expect(css).toMatch(/:root\[data-theme='sepia'\]\s*,\s*\.reader-surface\[data-theme='sepia'\]/)
    expect(css).toMatch(/:root\[data-theme='night'\]\s*,\s*\.reader-surface\[data-theme='night'\]/)

    const paperResetMatch = css.match(/\.reader-surface\[data-theme='paper'\]\s*\{([\s\S]*?)\}/)
    expect(paperResetMatch).not.toBeNull()
    const paperBlock = paperResetMatch?.[1] ?? ''
    expect(paperBlock).toContain('--paper: #f7f6f2')
    expect(paperBlock).toContain('--ink: #232830')
    for (const token of [
      '--paper-surface',
      '--ink-secondary',
      '--ink-tertiary',
      '--ink-indigo',
      '--cinnabar',
      '--cinnabar-wash',
      '--cinnabar-line',
      '--success',
      '--success-wash',
      '--warning',
      '--warning-wash',
      '--mist',
      '--mist-line',
      '--surface-shadow-card',
      '--surface-shadow-card-hover',
      '--surface-shadow-overlay',
    ]) {
      expect(paperBlock).toContain(token)
    }

    const sepiaMatch = css.match(
      /:root\[data-theme='sepia'\]\s*,\s*\.reader-surface\[data-theme='sepia'\]\s*\{([\s\S]*?)\}/,
    )
    expect(sepiaMatch).not.toBeNull()
    const sepiaBlock = sepiaMatch?.[1] ?? ''
    for (const token of [
      '--cinnabar',
      '--cinnabar-wash',
      '--cinnabar-line',
      '--surface-shadow-card',
      '--surface-shadow-card-hover',
      '--surface-shadow-overlay',
    ]) {
      expect(sepiaBlock).toContain(token)
    }

    const themeInlineMatch = css.match(/@theme\s+inline\s*\{([\s\S]*?)\}/)
    expect(themeInlineMatch).not.toBeNull()
    const themeInlineBlock = themeInlineMatch?.[1] ?? ''
    for (const entry of [
      '--color-paper: var(--paper)',
      '--color-paper-surface: var(--paper-surface)',
      '--color-ink: var(--ink)',
      '--color-mist-line: var(--mist-line)',
      '--shadow-card: var(--surface-shadow-card)',
      '--shadow-card-hover: var(--surface-shadow-card-hover)',
      '--shadow-overlay: var(--surface-shadow-overlay)',
    ]) {
      expect(themeInlineBlock).toContain(entry)
    }
  })
})
