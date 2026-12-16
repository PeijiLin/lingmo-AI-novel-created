<script setup lang="ts">
/**
 * 任务模式对话框群：取消确认、已取消重启、章末切换模式。
 * 三份执行模式选择统一由 RunExecutionModeChoice 渲染，保留原有 data-* 钩子。
 */
import { RefreshCw } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import type { BookExecutionMode } from '@/api/wholeBook'
import RunExecutionModeChoice from './RunExecutionModeChoice.vue'

defineProps<{
  cancelConfirmOpen: boolean
  isCancelled: boolean
  planMatches: boolean
  confirmedPlanId?: number | null
  confirmedPlanVersion?: number | null
  canSwitchRun: boolean
  creating: boolean
  busy: boolean
  restartMode: BookExecutionMode
  switchMode: BookExecutionMode
  switchOpen: boolean
}>()

const emit = defineEmits<{
  'cancel-dismiss': []
  'cancel-confirm': []
  restart: []
  'switch-confirm': []
  'update:restartMode': [value: BookExecutionMode]
  'update:switchMode': [value: BookExecutionMode]
  'update:switchOpen': [value: boolean]
}>()
</script>

<template>
  <!-- 取消确认：取消为终结态，未确认不调接口 -->
  <section v-if="cancelConfirmOpen" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-cancel-dialog>
    <h4 class="text-xs font-semibold text-ink">确认取消整书任务？</h4>
    <p class="mt-1 text-xs leading-5 text-ink-secondary">
      取消后不可恢复：未交付与未就绪的章节会作废，已采用的正文保留。之后可在当前确认规划上重新启动。
    </p>
    <div class="mt-2 flex justify-end gap-2">
      <Button variant="ghost" size="sm" data-cancel-dismiss @click="emit('cancel-dismiss')">继续任务</Button>
      <Button variant="default" size="sm" :loading="busy" data-cancel-confirm @click="emit('cancel-confirm')">确认取消</Button>
    </div>
  </section>

  <!-- 已取消：不可恢复，但给出基于当前确认规划的重启出口 -->
  <section v-if="isCancelled" class="rounded border border-mist-line bg-paper/60 p-3" data-run-cancelled>
    <h4 class="text-xs font-semibold text-ink">任务已取消</h4>
    <p class="mt-1 text-xs leading-5 text-ink-secondary">
      已取消任务不可恢复，未交付章节已作废；已采用的正文保留。
    </p>
    <p v-if="!planMatches && confirmedPlanId" class="mt-1 text-xs leading-5 text-cinnabar" data-restart-plan-hint>
      当前确认规划已是第 {{ confirmedPlanVersion }} 版，重新启动将基于当前新版规划。
    </p>
    <RunExecutionModeChoice
      :model-value="restartMode"
      variant="stacked"
      data-prefix="restart-mode"
      name="run-restart-mode"
      legend="执行模式"
      workflow-label="工作流（逐章推进，默认）"
      @update:model-value="emit('update:restartMode', $event)"
    />
    <Button class="mt-2 w-full" variant="default" :loading="creating" data-restart-run @click="emit('restart')">
      <RefreshCw class="size-4" />
      基于当前确认规划重新启动
    </Button>
  </section>

  <!-- A6 章末切换模式：来源任务已结束，创建后继并复用已采用前缀 -->
  <section v-if="canSwitchRun" class="rounded border border-mist-line bg-paper/60 p-3" data-switch-run>
    <div v-if="!switchOpen" class="flex flex-wrap items-center gap-2">
      <Button variant="outline" size="sm" data-switch-open @click="emit('update:switchOpen', true)">
        <RefreshCw class="size-3.5" />
        切换模式继续
      </Button>
      <span class="text-caption text-ink-tertiary">已采用章节会复用，新任务从正文前缀之后继续</span>
    </div>
    <div v-else class="space-y-2">
      <p class="text-xs leading-5 text-ink-secondary">
        为剩余章节创建后继任务：已采用章节复用，新起点由后端按正文前缀重算；来源任务将归档为已取代。
      </p>
      <RunExecutionModeChoice
        :model-value="switchMode"
        data-prefix="switch-mode"
        name="run-switch-mode"
        @update:model-value="emit('update:switchMode', $event)"
      />
      <div class="flex flex-wrap gap-2">
        <Button size="sm" variant="default" :loading="creating" data-switch-confirm @click="emit('switch-confirm')">
          确认切换
        </Button>
        <Button size="sm" variant="ghost" @click="emit('update:switchOpen', false)">取消</Button>
      </div>
    </div>
  </section>
</template>
