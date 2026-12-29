<script setup lang="ts">
/**
 * 创作台右栏「AI 流水线」头部：正典徽标 / 正典缺失提示 / 动效开关 / 运行详情 / 回放 / 收起。
 * 从 CreatorView 拆出以保持单文件 ≤500 行；本组件只发事件，不持有状态。
 */
import { History, PanelRightClose, Play, Sparkles } from 'lucide-vue-next'
import { Button } from '@/components/ui'

defineProps<{
  canonPageCount: number
  taskId?: number | null
  motionEnabled: boolean
}>()

const emit = defineEmits<{
  'open-canon': []
  'toggle-motion': []
  'open-inspector': []
  'open-replay': []
  collapse: []
}>()
</script>

<template>
  <header class="flex shrink-0 flex-wrap items-center gap-x-2 gap-y-1.5 border-b border-mist-line px-3 py-2.5">
    <Sparkles class="size-4 shrink-0 text-cinnabar" />
    <h2 class="shrink-0 font-book text-sm font-semibold text-ink">AI 流水线</h2>
    <button
      v-if="canonPageCount > 0"
      data-canon-badge
      type="button"
      class="ml-1 shrink-0 rounded-full bg-cinnabar-wash px-1.5 text-caption text-cinnabar hover:underline"
      title="查看本书 Wiki 正典设定"
      @click="emit('open-canon')"
    >
      正典 {{ canonPageCount }} 页
    </button>
    <button
      v-else
      type="button"
      class="ml-1 shrink-0 whitespace-nowrap text-caption text-cinnabar hover:underline"
      title="未加载任何 Wiki 正典设定，AI 可能自由发挥；点击打开正典面板补充"
      @click="emit('open-canon')"
    >
      未加载正典设定<span class="hidden min-[1440px]:inline"> · 去补充</span>
    </button>
    <div class="ml-auto flex shrink-0 items-center gap-0.5">
      <Button
        variant="ghost"
        size="sm"
        :aria-pressed="motionEnabled"
        :title="motionEnabled ? '关闭动效' : '开启动效'"
        @click="emit('toggle-motion')"
      >
        <Sparkles class="size-3.5" />
        动效{{ motionEnabled ? '开' : '关' }}
      </Button>
      <Button v-if="taskId" variant="ghost" size="sm" @click="emit('open-inspector')">
        <History class="size-3.5" />
        运行详情
      </Button>
      <Button
        v-if="taskId"
        variant="ghost"
        size="sm"
        title="回放：逐步重看本次 AI 运行各阶段的产出"
        @click="emit('open-replay')"
      >
        <Play class="size-3.5" />
        回放
      </Button>
      <Button variant="ghost" size="icon-sm" aria-label="收起流水线" title="收起流水线" @click="emit('collapse')">
        <PanelRightClose class="size-4" />
      </Button>
    </div>
  </header>
</template>
