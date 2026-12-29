/**
 * 全局纸墨主题（纸白 / 护眼 / 夜墨）。
 *
 * 将主题写入 html[data-theme]，由 tokens.css 控制全局设计变量；
 * 选择默认「纸白」时移除 data-theme 属性，保持 :root 基准令牌生效。
 */
import { readonly, ref, type Ref } from 'vue'

export type AppTheme = 'paper' | 'sepia' | 'night'

export const APP_THEME_STORAGE_KEY = 'lingmo:app-theme'

export const APP_THEMES: ReadonlyArray<{ value: AppTheme; label: string; desc: string }> = [
  { value: 'paper', label: '纸白', desc: '素纸清朗' },
  { value: 'sepia', label: '护眼', desc: '暖宣柔光' },
  { value: 'night', label: '夜墨', desc: '沉墨护目' },
]

const VALID_THEMES = new Set<AppTheme>(['paper', 'sepia', 'night'])

const themeRef = ref<AppTheme>('paper')
const readonlyTheme: Readonly<Ref<AppTheme>> = readonly(themeRef)
let initialized = false

function normalizeTheme(raw: unknown): AppTheme {
  return typeof raw === 'string' && VALID_THEMES.has(raw as AppTheme) ? (raw as AppTheme) : 'paper'
}

function readStoredTheme(): AppTheme {
  try {
    return normalizeTheme(localStorage.getItem(APP_THEME_STORAGE_KEY))
  } catch {
    return 'paper'
  }
}

function applyThemeToDocument(next: AppTheme) {
  if (typeof document === 'undefined') return
  if (next === 'paper') {
    delete document.documentElement.dataset.theme
  } else {
    document.documentElement.dataset.theme = next
  }
}

function persistTheme(next: AppTheme) {
  try {
    localStorage.setItem(APP_THEME_STORAGE_KEY, next)
  } catch {
    /* 隐私模式或存储受限时忽略 */
  }
}

/** 启动前读取持久化主题并应用到根元素 */
export function initAppTheme(): AppTheme {
  const resolved = readStoredTheme()
  themeRef.value = resolved
  initialized = true
  applyThemeToDocument(resolved)
  return resolved
}

export function useAppTheme(): {
  theme: Readonly<Ref<AppTheme>>
  setTheme: (next: AppTheme) => void
  cycleTheme: () => void
} {
  if (!initialized) {
    initAppTheme()
  }

  function setTheme(next: AppTheme) {
    const resolved = normalizeTheme(next)
    themeRef.value = resolved
    initialized = true
    applyThemeToDocument(resolved)
    persistTheme(resolved)
  }

  function cycleTheme() {
    const currentIndex = APP_THEMES.findIndex((item) => item.value === themeRef.value)
    const nextItem = APP_THEMES[(currentIndex + 1) % APP_THEMES.length] ?? APP_THEMES[0]!
    setTheme(nextItem.value)
  }

  return {
    theme: readonlyTheme,
    setTheme,
    cycleTheme,
  }
}
