<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useCommandPalette } from '@/composables/useCommandPalette'
import type { PaletteCommand } from '@/utils/commandPalette'
import { Button } from '@/components/ui'

const props = defineProps<{ commands: PaletteCommand[] }>()
const emit = defineEmits<{ close: [] }>()

const palette = useCommandPalette(() => props.commands)
const inputRef = ref<HTMLInputElement | null>(null)

watch(() => palette.open.value, (v) => {
  if (v) setTimeout(() => inputRef.value?.focus(), 0)
})

function onKey(e: KeyboardEvent) {
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    palette.open.value = true
  } else if (e.key === 'Escape' && palette.open.value) {
    palette.close()
    emit('close')
  }
}

onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))

const activeCmd = computed(() => palette.filtered.value[palette.activeIndex.value])
function onInputKey(e: KeyboardEvent) {
  if (e.key === 'ArrowDown') { e.preventDefault(); palette.activeIndex.value = Math.min(palette.activeIndex.value + 1, palette.filtered.value.length - 1) }
  else if (e.key === 'ArrowUp') { e.preventDefault(); palette.activeIndex.value = Math.max(palette.activeIndex.value - 1, 0) }
  else if (e.key === 'Enter') { e.preventDefault(); const c = activeCmd.value; if (c) palette.execute(c) }
}
</script>

<template>
  <div v-if="palette.open.value" class="fixed inset-0 z-50 flex items-start justify-center bg-ink/30 pt-24" @click.self="palette.close()">
    <div class="w-full max-w-lg rounded-lg border border-mist-line bg-paper-surface shadow-lg">
      <input
        ref="inputRef"
        v-model="palette.query.value"
        class="w-full border-b border-mist-line bg-transparent px-3 py-2 text-sm text-ink outline-none"
        placeholder="文房：搜索命令…"
        @keydown="onInputKey"
      />
      <ul class="max-h-72 overflow-y-auto py-1">
        <li
          v-for="(cmd, i) in palette.filtered.value"
          :key="cmd.id"
          class="cursor-pointer px-3 py-2 text-sm"
          :class="i === palette.activeIndex.value ? 'bg-cinnabar-wash text-cinnabar' : 'text-ink'"
          @click="palette.execute(cmd)"
        >
          <div class="font-medium">{{ cmd.label }}</div>
          <div v-if="cmd.hint" class="text-caption text-ink-tertiary">{{ cmd.hint }}</div>
        </li>
        <li v-if="palette.filtered.value.length === 0" class="px-3 py-6 text-center text-xs text-ink-tertiary">
          没有匹配的命令。
        </li>
      </ul>
      <div class="border-t border-mist-line px-3 py-1.5 text-right">
        <Button variant="ghost" size="sm" @click="palette.close()">关闭</Button>
      </div>
    </div>
  </div>
</template>
