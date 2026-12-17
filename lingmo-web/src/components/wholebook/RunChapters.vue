<script setup lang="ts">
/**
 * 章节进度区（原 RunChapterList）：章节卡、连续选择、候选正文审阅、
 * 连续性误报裁定与批量放行、失败章重试与换版重写入口。
 * 全部状态来自 useWholeBook store（选择/候选/重写/待裁定），本组件只渲染与转发事件。
 */
import { Check, ChevronDown, ChevronUp, RefreshCw, RotateCcw } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import type { BookRunChapter } from '@/api/wholeBook'
import { RUN_STATUS_LABEL, adoptable, stageLabel, useWholeBook } from '@/composables/useWholeBookStore'

const store = useWholeBook()
const {
  run, runBusy, selectedOrdinals, openOrdinal, candidate, candidateLoading,
  adjudicating, conflicts, pendingChecks, scanning, scanned, batchBusy, confirmBatch,
  firstAdoptableOrdinal, blockingChapter, adoptionBlocked, selectionComplete,
} = store

const retrying = runBusy
const adopting = () => runBusy.value === 'adopting'

function openChapter(chapter: BookRunChapter) {
  void store.openChapter(chapter)
}

function toggleAll() {
  if (selectionComplete.value && selectedOrdinals.value.length) selectedOrdinals.value = []
  else store.selectAllAdoptable()
}
</script>

<template>
  <section v-if="run" class="mt-2" aria-label="章节进度" data-run-chapters>
    <div class="flex flex-wrap items-center gap-2">
      <h4 class="text-xs font-semibold text-ink-secondary">章节（{{ run.chapters.length }}）</h4>
      <button
        v-if="firstAdoptableOrdinal != null"
        type="button"
        class="rounded border border-mist-line px-1.5 py-0.5 text-caption text-ink-secondary hover:border-ink-indigo/40 hover:text-ink"
        data-select-all
        @click="toggleAll"
      >
        {{ selectionComplete && selectedOrdinals.length ? '取消全选' : '全选可采用的章节' }}
      </button>
      <span v-if="selectionComplete" class="text-caption text-cinnabar" data-selection-hint>
        已选 {{ selectedOrdinals.length }} 章（连续）
      </span>
    </div>

    <div class="mt-2 space-y-1.5">
      <div
        v-for="chapter in run.chapters"
        :key="chapter.chapterKey"
        class="rounded border border-mist-line bg-paper/60 px-3 py-2"
        :data-run-chapter-ordinal="chapter.ordinal"
      >
        <div class="flex flex-wrap items-center gap-2">
          <label
            v-if="adoptable(chapter) && firstAdoptableOrdinal != null && chapter.ordinal >= firstAdoptableOrdinal"
            class="flex items-center gap-1.5"
          >
            <input
              type="checkbox"
              :checked="selectedOrdinals.includes(chapter.ordinal)"
              :data-adopt-check="chapter.ordinal"
              @change="store.toggleSelect(chapter.ordinal)"
            />
          </label>
          <span class="font-book text-xs font-semibold text-cinnabar">第 {{ chapter.ordinal }} 章</span>
          <Badge variant="outline">
            {{ chapter.status === 'ADOPTED' ? `已采用·v${chapter.adoptedContentRevision}` : RUN_STATUS_LABEL[chapter.status] ?? chapter.status }}
          </Badge>
          <span
            v-if="chapter.status === 'RUNNING' && chapter.currentStage"
            class="rounded bg-cinnabar-wash px-1.5 py-0.5 text-caption text-cinnabar"
            data-chapter-stage
          >
            {{ stageLabel(chapter.currentStage) }}中
          </span>
          <span class="text-caption text-ink-secondary">
            {{ chapter.actualWords ? `${chapter.actualWords}/${chapter.targetWords} 字` : `目标 ${chapter.targetWords} 字` }}
            <template v-if="chapter.candidateId"> · 候选 v{{ chapter.attempt }}</template>
            <template v-if="chapter.qualityMode"> · {{ chapter.qualityMode === 'PRECISE' ? '精确提档' : '精修提档' }}</template>
            <template v-if="chapter.tokensUsed"> · {{ chapter.tokensUsed }} tokens</template>
            <template v-if="chapter.continuityReady"> · 连续性通过</template>
          </span>
          <span v-if="chapter.failureReason" class="text-caption text-cinnabar">
            {{ chapter.failureReason }}<template v-if="chapter.retryAt">（稍后可重试）</template>
          </span>
          <div class="ml-auto flex items-center gap-1">
            <!-- 需处理章：重跑 / 提取重试 -->
            <Button
              v-if="chapter.status === 'NEEDS_ATTENTION'"
              variant="ghost"
              size="sm"
              :aria-label="`重跑第 ${chapter.ordinal} 章`"
              :loading="retrying === 'retrying'"
              @click="store.retryStep(chapter)"
            >
              <RotateCcw class="size-3.5" />
            </Button>
            <Button
              v-if="chapter.status === 'NEEDS_ATTENTION' && chapter.candidateId"
              variant="ghost"
              size="sm"
              :aria-label="`重试提取第 ${chapter.ordinal} 章`"
              :loading="retrying === 'retrying'"
              @click="store.retryExtraction(chapter)"
            >
              <RefreshCw class="size-3.5" />
            </Button>
            <Button
              v-if="adoptable(chapter)"
              variant="ghost"
              size="sm"
              :aria-label="`换版重写第 ${chapter.ordinal} 章`"
              data-rewrite-open
              @click="store.openRewrite(chapter)"
            >
              重写
            </Button>
            <Button variant="ghost" size="sm" :aria-label="`查看第 ${chapter.ordinal} 章过程`" data-chapter-activity @click="store.focusChapterActivity(chapter)">
              过程
            </Button>
            <Button variant="ghost" size="sm" :aria-label="`查看第 ${chapter.ordinal} 章候选`" @click="openChapter(chapter)">
              <ChevronDown v-if="openOrdinal !== chapter.ordinal" class="size-3.5" />
              <ChevronUp v-else class="size-3.5" />
            </Button>
          </div>
        </div>

        <!-- 候选正文审阅 -->
        <div v-if="openOrdinal === chapter.ordinal" class="mt-2 border-t border-mist-line pt-2" :data-candidate-view="chapter.ordinal">
          <div v-if="candidateLoading" class="py-4 text-center text-xs text-ink-secondary">候选正文加载中…</div>
          <template v-else-if="candidate">
            <p
              v-if="candidate.continuity?.report?.summary"
              class="mb-2 rounded bg-cinnabar-wash/50 px-2 py-1 text-xs leading-5 text-ink-secondary"
              data-candidate-summary
            >
              连续性摘要：{{ candidate.continuity.report.summary }}
            </p>
            <p v-for="warning in candidate.continuity?.report?.warnings ?? []" :key="warning" class="mb-1 text-xs text-cinnabar">
              {{ warning }}
            </p>
            <div
              v-for="check in (candidate.continuity?.report?.checks ?? []).filter((c) => c.verdict !== 'PASS')"
              :key="check.checkId ?? check.description"
              class="mb-1 flex flex-wrap items-center gap-1.5"
              :data-continuity-check="check.checkId"
            >
              <span class="text-xs text-cinnabar">
                {{ check.description }}（{{ check.verdict }}）{{ check.reason ? `：${check.reason}` : '' }}
              </span>
              <span v-if="check.adjudicated" class="text-caption text-ink-tertiary">已裁定误报</span>
              <Button
                v-else
                variant="ghost"
                size="sm"
                :disabled="!check.checkId"
                :loading="adjudicating"
                :data-adjudicate="check.checkId"
                @click="store.adjudicateCheck(check.checkId)"
              >
                裁定误报
              </Button>
            </div>
            <pre class="max-h-80 overflow-y-auto whitespace-pre-wrap rounded bg-paper px-3 py-2 font-book text-sm leading-7 text-ink" data-candidate-text>{{ candidate.text }}</pre>
          </template>
          <div v-else-if="chapter.candidateId == null" class="py-2 text-xs text-ink-secondary">本章尚未生成候选稿。</div>
        </div>
      </div>
    </div>

    <!-- 待裁定汇总：跨章收集未通过判定，一次批量放行 -->
    <div class="mt-3 rounded border border-mist-line p-2" data-pending-checks>
      <div class="flex items-center justify-between gap-2">
        <span class="text-xs text-ink-secondary">待裁定连续性问题</span>
        <Button variant="ghost" size="sm" :loading="scanning" data-scan-issues @click="store.scanIssues()">
          汇总待裁定
        </Button>
      </div>
      <ul v-if="pendingChecks.length" class="mt-1 space-y-1">
        <li
          v-for="check in pendingChecks"
          :key="check.chapterKey + check.checkId"
          class="text-xs leading-5 text-cinnabar"
          :data-pending-check="check.checkId"
        >
          第 {{ check.chapterOrdinal }} 章 · {{ check.description || check.kind }}（{{ check.verdict }}）
          {{ check.reason ? `：${check.reason}` : '' }}
        </li>
        <li class="pt-1">
          <Button variant="ghost" size="sm" :loading="batchBusy" data-batch-adjudicate @click="store.adjudicateAll()">
            {{ confirmBatch ? `确认全部放行（${pendingChecks.length} 项）` : '全部按误报放行' }}
          </Button>
        </li>
      </ul>
      <p v-else-if="scanned" class="mt-1 text-xs text-ink-tertiary">没有待裁定项。</p>
    </div>

    <!-- 阻断提示：首个未采用章尚未就绪时，采用操作被阻塞 -->
    <div v-if="adoptionBlocked && blockingChapter" class="mt-3 rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-adoption-blocked>
      <h4 class="text-xs font-semibold text-cinnabar">第 {{ blockingChapter.ordinal }} 章尚未就绪，暂无法采用后续章节</h4>
      <p class="mt-1 text-caption leading-5 text-ink-secondary">
        采用须从首个未采用章节开始连续选择；请先处理
        <span class="font-semibold text-cinnabar">第 {{ blockingChapter.ordinal }} 章</span>
        （
        <template v-if="blockingChapter.status === 'RUNNING'">生成中，请等待完成</template>
        <template v-else-if="blockingChapter.status === 'NEEDS_ATTENTION'">需处理，可重试或换版重写</template>
        <template v-else-if="blockingChapter.status === 'PENDING'">排队中，请稍候</template>
        <template v-else-if="blockingChapter.failureReason">{{ blockingChapter.failureReason }}</template>
        <template v-else>状态异常</template>
        ），就绪后即可连续采用。
      </p>
    </div>

    <!-- 批量采用 -->
    <Button
      v-if="selectionComplete && selectedOrdinals.length > 0"
      class="mt-3 w-full"
      variant="cinnabar"
      :loading="adopting()"
      data-adopt-run
      @click="store.adoptSelected()"
    >
      <Check class="size-4" />
      采用 {{ selectedOrdinals.length }} 章（第 {{ selectedOrdinals[0] }}–{{ selectedOrdinals[selectedOrdinals.length - 1] }} 章）
    </Button>
    <ul v-if="conflicts.length" class="mt-2 space-y-1" data-adopt-conflicts>
      <li v-for="(conflict, index) in conflicts" :key="index" class="text-xs text-cinnabar">
        {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
      </li>
    </ul>
    <p v-if="conflicts.some((c) => c.type === 'DRAFT_VERSION')" class="mt-1 text-caption leading-5 text-ink-secondary">
      草稿已被手动编辑或填入正文，修订号不匹配。请到章节创作台清空该章草稿后重新采用，或在创作台删除该章后重试。
    </p>
  </section>
</template>
