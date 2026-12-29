/**
 * 创作台「边批模式」状态（仅 ≥1536px 宽屏生效，默认关闭，持久化于 localStorage）。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

export const MARGIN_NOTES_KEY = 'lingmo:creator-margin-notes'
const ULTRA_WIDE_BREAKPOINT = 1536

function readMarginNotesPref(): boolean {
  try {
    return typeof window !== 'undefined' && window.localStorage.getItem(MARGIN_NOTES_KEY) === '1'
  } catch {
    return false
  }
}

export function useCreatorMarginNotes() {
  const isUltraWide = ref(typeof window !== 'undefined' && window.innerWidth >= ULTRA_WIDE_BREAKPOINT)
  const marginNotesPref = ref(readMarginNotesPref())
  const marginNotesActive = computed(() => isUltraWide.value && marginNotesPref.value)

  function syncUltraWide() {
    isUltraWide.value = window.innerWidth >= ULTRA_WIDE_BREAKPOINT
  }

  function toggleMarginNotes() {
    marginNotesPref.value = !marginNotesPref.value
    try {
      window.localStorage.setItem(MARGIN_NOTES_KEY, marginNotesPref.value ? '1' : '0')
    } catch {
      // 隐私模式/配额不足时忽略持久化失败
    }
  }

  onMounted(() => window.addEventListener('resize', syncUltraWide))
  onBeforeUnmount(() => window.removeEventListener('resize', syncUltraWide))

  return { isUltraWide, marginNotesPref, marginNotesActive, toggleMarginNotes }
}
