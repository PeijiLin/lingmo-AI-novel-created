<script setup lang="ts">
/**
 * 无任务时的整书任务启动表单：执行模式 / 质量档 / 先试写 / 启动任务。
 * 本地表单状态独立于卷章选中：左栏选章只更新选中样式，不改动这里。
 */
import { ref } from 'vue'
import { BookOpen } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { BookExecutionMode, CreationMode } from '@/api/wholeBook'

const store = useWholeBook()
const { runBusy } = store

const trialEnabled = ref(true)
const executionMode = ref<BookExecutionMode>('WORKFLOW')
/** 质量档：后端章内 L2 适配完成前只有 STANDARD 可选 */
const qualityOptions: Array<{ value: CreationMode; label: string; ready: boolean }> = [
  { value: 'STANDARD', label: '标准', ready: true },
  { value: 'FAST', label: '快速', ready: false },
  { value: 'REFINED', label: '精修', ready: false },
  { value: 'PRECISE', label: '精确定稿', ready: false },
]

function submitCreate() {
  void store.createRun({
    trialEnabled: trialEnabled.value,
    executionMode: executionMode.value,
    mode: 'STANDARD',
  })
}
</script>

<template>
  <section
    class="rounded-lg border border-mist-line bg-paper-surface p-4"
    aria-label="启动整书任务"
    data-run-start
  >
    <p class="text-sm leading-6 text-ink-secondary">规划已确认，可启动整书任务连续生成剩余章节。</p>

    <fieldset class="mt-4">
      <legend class="text-xs font-semibold text-ink">执行模式</legend>
      <label class="mt-2 flex items-start gap-2 rounded border border-mist-line bg-paper/60 px-3 py-2">
        <input
          v-model="executionMode"
          type="radio"
          value="WORKFLOW"
          data-execution-mode-workflow
        />
        <span class="text-xs leading-5 text-ink-secondary">
          工作流
          <span class="block text-caption text-ink-tertiary">固定流程按章推进，稳定可预期</span>
        </span>
      </label>
      <label class="mt-1.5 flex items-start gap-2 rounded border border-mist-line bg-paper/60 px-3 py-2">
        <input
          v-model="executionMode"
          type="radio"
          value="AUTONOMOUS"
          data-execution-mode-autonomous
        />
        <span class="text-xs leading-5 text-ink-secondary">
          自主导演
          <span class="block text-caption text-ink-tertiary">导演按任务黑板选择动作（问询/提案/重写），费用与决策次数可见；需后端开启自主创作</span>
        </span>
      </label>
    </fieldset>

    <fieldset class="mt-3">
      <legend class="text-xs font-semibold text-ink">质量档</legend>
      <div class="mt-2 flex flex-wrap gap-1.5">
        <label
          v-for="option in qualityOptions"
          :key="option.value"
          :class="[
            'flex items-center gap-1.5 rounded border px-2.5 py-1.5 text-xs transition-colors',
            option.ready
              ? 'cursor-pointer border-mist-line text-ink-secondary hover:border-ink-indigo/40'
              : 'cursor-not-allowed border-dashed border-mist-line text-ink-tertiary',
          ]"
        >
          <input type="radio" :value="option.value" :disabled="!option.ready" :data-quality-mode="option.value" />
          {{ option.label }}
          <span v-if="!option.ready" class="text-caption">待接入</span>
        </label>
      </div>
    </fieldset>

    <label class="mt-3 flex items-start gap-2 rounded border border-mist-line bg-paper/60 px-3 py-2">
      <input v-model="trialEnabled" type="checkbox" class="mt-0.5" data-trial-enabled />
      <span class="text-xs leading-5 text-ink-secondary">
        先试写第一章
        <span class="block text-caption text-ink-tertiary">任务先生成首章候选，你确认后继续剩余章节（推荐）</span>
      </span>
    </label>

    <Button
      class="mt-4 w-full"
      variant="default"
      :loading="runBusy === 'creating'"
      data-create-run
      @click="submitCreate"
    >
      <BookOpen class="size-4" />
      启动整书任务
    </Button>
  </section>
</template>
