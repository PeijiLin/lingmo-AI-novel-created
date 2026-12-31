<script setup lang="ts">
/**
 * 无任务时的整书任务启动表单（开卷卡）：
 * 执行模式 / 质量档 / 先试写 / 启动任务——两列选项卡＋选中态，首屏聚焦。
 * 本地表单状态独立于卷章选中：左栏选章只更新选中样式，不改动这里。
 */
import { computed, ref, watch } from 'vue'
import { BookOpen } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { BookExecutionMode, CreationMode } from '@/api/wholeBook'

const store = useWholeBook()
const { runBusy } = store
const autonomousEnabled = computed(() => store.autonomousEnabled?.value ?? true)

const trialEnabled = ref(true)
const executionMode = ref<BookExecutionMode>('WORKFLOW')
const qualityChoice = ref<CreationMode>('STANDARD')

watch(autonomousEnabled, (enabled) => {
  if (!enabled && executionMode.value === 'AUTONOMOUS') {
    executionMode.value = 'WORKFLOW'
  }
}, { immediate: true })
/** 质量档：后端章内 L2 适配完成前只有 STANDARD 可选 */
const qualityOptions: Array<{ value: CreationMode; label: string; ready: boolean }> = [
  { value: 'STANDARD', label: '标准', ready: true },
  { value: 'FAST', label: '快速', ready: false },
  { value: 'REFINED', label: '精修', ready: false },
  { value: 'PRECISE', label: '精确定稿', ready: false },
]

function optionCardClass(active: boolean): string {
  return active
    ? 'border-ink-indigo bg-ink-indigo/[0.04] shadow-card'
    : 'border-mist-line bg-paper hover:border-ink-indigo/40'
}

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
    class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-card"
    aria-label="启动整书任务"
    data-run-start
  >
    <header class="border-b border-mist-line px-6 pb-4 pt-5">
      <p class="text-caption font-medium tracking-wide text-ink-tertiary">整书任务 · 尚未开始</p>
      <h2 class="mt-1 font-book text-title font-bold text-ink">规划已确认，启动整书创作</h2>
      <p class="mt-1.5 text-body-sm leading-6 text-ink-secondary">
        按确认版规划连续生成剩余章节。默认先试写第一章，经你确认后再继续，过程中可随时暂停。
      </p>
    </header>

    <div class="space-y-5 px-6 py-5">
      <fieldset>
        <legend class="text-xs font-semibold text-ink">执行模式</legend>
        <div class="mt-2 grid gap-2 sm:grid-cols-2">
          <label
            class="flex cursor-pointer items-start gap-2.5 rounded-md border px-3.5 py-3 transition-colors duration-150 ease-[var(--ease-paper)]"
            :class="optionCardClass(executionMode === 'WORKFLOW')"
          >
            <input
              v-model="executionMode"
              type="radio"
              value="WORKFLOW"
              class="mt-0.5 accent-[var(--ink-indigo)]"
              data-execution-mode-workflow
            />
            <span class="min-w-0">
              <span class="flex flex-wrap items-center gap-1.5 text-body-sm font-semibold text-ink">
                工作流
                <span class="rounded-sm bg-ink-indigo/10 px-1.5 py-px text-caption font-semibold text-ink-indigo">推荐</span>
              </span>
              <span class="mt-0.5 block text-caption leading-5 text-ink-secondary">固定流程按章推进，稳定可预期。</span>
            </span>
          </label>
          <label
            class="flex items-start gap-2.5 rounded-md border px-3.5 py-3 transition-colors duration-150 ease-[var(--ease-paper)]"
            :class="[
              autonomousEnabled ? 'cursor-pointer' : 'cursor-not-allowed border-dashed opacity-75',
              optionCardClass(autonomousEnabled && executionMode === 'AUTONOMOUS'),
            ]"
          >
            <input
              v-model="executionMode"
              type="radio"
              value="AUTONOMOUS"
              :disabled="!autonomousEnabled"
              class="mt-0.5 accent-[var(--ink-indigo)]"
              data-execution-mode-autonomous
            />
            <span class="min-w-0">
              <span class="flex flex-wrap items-center gap-1.5 text-body-sm font-semibold text-ink">
                自主导演
                <span
                  v-if="!autonomousEnabled"
                  class="rounded-sm bg-mist-line/60 px-1.5 py-px text-caption font-medium text-ink-tertiary"
                >
                  未开启
                </span>
              </span>
              <span class="mt-0.5 block text-caption leading-5 text-ink-secondary">
                {{
                  autonomousEnabled
                    ? '导演按任务黑板选择动作（问询 / 提案 / 重写），费用与决策次数可见。'
                    : '当前环境未开启自主导演（后端 novel.book-creation.autonomous-enabled=false）。'
                }}
              </span>
            </span>
          </label>
        </div>
      </fieldset>

      <fieldset>
        <legend class="text-xs font-semibold text-ink">质量档</legend>
        <div class="mt-2 flex flex-wrap gap-1.5">
          <label
            v-for="option in qualityOptions"
            :key="option.value"
            :class="[
              'flex items-center gap-1.5 rounded-md border px-2.5 py-1.5 text-xs transition-colors',
              option.ready
                ? 'cursor-pointer border-mist-line bg-paper text-ink-secondary hover:border-ink-indigo/40'
                : 'cursor-not-allowed border-dashed border-mist-line bg-paper text-ink-tertiary',
            ]"
          >
            <input
              v-model="qualityChoice"
              type="radio"
              :value="option.value"
              :disabled="!option.ready"
              class="size-3.5 accent-[var(--ink-indigo)]"
              :data-quality-mode="option.value"
            />
            {{ option.label }}
            <span v-if="!option.ready" class="text-caption">待接入</span>
          </label>
        </div>
      </fieldset>

      <label
        class="flex cursor-pointer items-start gap-2.5 rounded-md border px-3.5 py-3 transition-colors duration-150 ease-[var(--ease-paper)]"
        :class="trialEnabled ? 'border-ink-indigo/50 bg-ink-indigo/[0.04]' : 'border-mist-line bg-paper hover:border-ink-indigo/40'"
      >
        <input v-model="trialEnabled" type="checkbox" class="mt-0.5 accent-[var(--ink-indigo)]" data-trial-enabled />
        <span class="min-w-0">
          <span class="flex flex-wrap items-center gap-1.5 text-body-sm font-semibold text-ink">
            先试写第一章
            <span class="rounded-sm bg-ink-indigo/10 px-1.5 py-px text-caption font-semibold text-ink-indigo">推荐</span>
          </span>
          <span class="mt-0.5 block text-caption leading-5 text-ink-secondary">
            任务先生成首章候选，你确认后继续剩余章节；不满意可换版重写或缩减范围。
          </span>
        </span>
      </label>
    </div>

    <footer class="flex flex-wrap items-center gap-x-4 gap-y-2 border-t border-mist-line bg-paper px-6 py-4">
      <Button
        class="min-w-[168px]"
        variant="default"
        :loading="runBusy === 'creating'"
        data-create-run
        @click="submitCreate"
      >
        <BookOpen class="size-4" />
        启动整书任务
      </Button>
      <p class="min-w-0 flex-1 text-caption leading-5 text-ink-tertiary">
        启动后：顶部出现任务胶囊条，中栏进入当前章稿纸；导演需要你决定时会在右栏「待办」出现决策卡。
      </p>
    </footer>
  </section>
</template>