<script setup lang="ts">
/**
 * 整书任务启动表单：执行模式、质量档与试写开关；提交时把选择交给父面板创建任务。
 */
import { ref } from 'vue'
import { BookOpen } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import type { BookExecutionMode, CreationMode } from '@/api/wholeBook'
import RunExecutionModeChoice from './RunExecutionModeChoice.vue'

withDefaults(defineProps<{ creating?: boolean }>(), { creating: false })

const emit = defineEmits<{
  create: [payload: { trialEnabled: boolean; executionMode: BookExecutionMode; mode: CreationMode }]
}>()

const trialEnabled = ref(true)
const executionMode = ref<BookExecutionMode>('WORKFLOW')
const qualityMode = ref<CreationMode>('STANDARD')

/** 质量档：后端当前只接入 STANDARD（章内 L2 适配完成前其余档位不可选） */
const qualityOptions: Array<{ value: CreationMode; label: string; ready: boolean }> = [
  { value: 'STANDARD', label: '标准', ready: true },
  { value: 'FAST', label: '快速', ready: false },
  { value: 'REFINED', label: '精修', ready: false },
  { value: 'PRECISE', label: '精确定稿', ready: false },
]

function submit() {
  emit('create', {
    trialEnabled: trialEnabled.value,
    executionMode: executionMode.value,
    mode: qualityMode.value,
  })
}
</script>

<template>
  <section aria-label="启动整书任务">
    <p class="text-sm leading-6 text-ink-secondary">
      规划已确认，可启动整书任务连续生成剩余章节。
    </p>
    <RunExecutionModeChoice
      v-model="executionMode"
      variant="fieldset"
      data-prefix="execution-mode"
      name="run-execution-mode"
      legend="执行模式"
      workflow-hint="固定流程按章推进，稳定可预期"
      autonomous-hint="导演按任务黑板选择动作（问询/提案/重写），费用与决策次数可见；需后端开启自主创作"
    />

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
          <input
            v-model="qualityMode"
            type="radio"
            :value="option.value"
            :disabled="!option.ready"
            :data-quality-mode="option.value"
          />
          {{ option.label }}
          <span v-if="!option.ready" class="text-caption">待接入</span>
        </label>
      </div>
    </fieldset>

    <label class="mt-3 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
      <input v-model="trialEnabled" type="checkbox" class="mt-0.5" data-trial-enabled />
      <span class="text-xs leading-5 text-ink-secondary">
        先试写第一章
        <span class="block text-caption text-ink-tertiary">任务先生成首章候选，你确认后继续剩余章节（推荐）</span>
      </span>
    </label>
    <Button class="mt-4 w-full" variant="default" :loading="creating" data-create-run @click="submit">
      <BookOpen class="size-4" />
      启动整书任务
    </Button>
  </section>
</template>
