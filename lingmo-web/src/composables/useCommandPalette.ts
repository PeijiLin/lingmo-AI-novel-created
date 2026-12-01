import { computed, ref, watch } from 'vue'
import { fuzzyScore, type PaletteCommand } from '@/utils/commandPalette'

export function useCommandPalette(commands: () => PaletteCommand[]) {
  const open = ref(false)
  const query = ref('')
  const activeIndex = ref(0)

  const filtered = computed(() => {
    const all = commands()
    const q = query.value.trim()
    if (!q) return all
    return all
      .map((c) => ({ c, s: fuzzyScore(q, c.label + (c.hint ? ' ' + c.hint : '')) }))
      .filter((x) => x.s >= 0)
      .sort((a, b) => b.s - a.s)
      .map((x) => x.c)
  })

  watch(filtered, () => { activeIndex.value = 0 })

  function execute(cmd: PaletteCommand) {
    open.value = false
    query.value = ''
    try { cmd.run() } catch { /* ignore */ }
  }

  function close() { open.value = false; query.value = '' }

  return { open, query, activeIndex, filtered, execute, close }
}
