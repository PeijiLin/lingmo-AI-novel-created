<script setup lang="ts">
/**
 * 全局主题切换器（纸白 / 宣黄 / 夜墨）：
 * 统一复用 DropdownMenu + DropdownItem，以勾选图标与仅读屏文本标示当前主题，
 * 避免在 role="menuitem" 上设置无效的 aria-checked 属性。
 */
import { computed, ref, type Component } from 'vue'
import { Check, Eye, Moon, Sun } from 'lucide-vue-next'
import { DropdownItem, DropdownMenu } from '@/components/ui'
import { APP_THEMES, useAppTheme, type AppTheme } from '@/composables/useAppTheme'

withDefaults(
  defineProps<{
    align?: 'start' | 'center' | 'end'
  }>(),
  {
    align: 'end',
  },
)

const { theme, setTheme } = useAppTheme()
const open = ref(false)

const themeIcons: Record<AppTheme, Component> = {
  paper: Sun,
  sepia: Eye,
  night: Moon,
}

const activeThemeMeta = computed(
  () => APP_THEMES.find((item) => item.value === theme.value) ?? APP_THEMES[0]!,
)
</script>

<template>
  <DropdownMenu v-model:open="open" :align="align">
    <template #trigger>
      <button
        type="button"
        data-theme-trigger
        aria-label="切换主题"
        :title="`切换主题 · 当前：${activeThemeMeta.label}`"
        class="liquid-glass-control inline-flex size-9 items-center justify-center rounded-full text-ink-secondary hover:text-ink focus-visible:outline-solid focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ink-indigo/60"
      >
        <component :is="themeIcons[theme]" class="size-4" aria-hidden="true" />
      </button>
    </template>
    <DropdownItem
      v-for="item in APP_THEMES"
      :key="item.value"
      :data-theme-option="item.value"
      @select="setTheme(item.value)"
    >
      <component :is="themeIcons[item.value]" class="size-3.5 shrink-0 text-ink-secondary" aria-hidden="true" />
      <span class="flex-1">
        <span class="font-medium">{{ item.label }}</span>
        <span class="ml-1.5 text-caption text-ink-tertiary">{{ item.desc }}</span>
      </span>
      <template v-if="theme === item.value">
        <Check class="size-3.5 shrink-0 text-ink-indigo" aria-hidden="true" />
        <span class="sr-only">（当前）</span>
      </template>
    </DropdownItem>
  </DropdownMenu>
</template>
