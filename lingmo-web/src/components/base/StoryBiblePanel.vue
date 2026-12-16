<script setup lang="ts">
/**
 * 设定集面板（P1）：AI 生成世界观/主线/结局/人物卡与关系/设定条目 → 作者编辑 → 确认 → 应用。
 *
 * 应用后人物落到知识库角色卡、设定落到正典页、世界观写入作品信息（同名保留用户版，回执显示冲突）。
 * 应用只处理“落地”；落地后的日常编辑以知识库为准。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { BookMarked, Check, RefreshCw, Wand2 } from 'lucide-vue-next'
import { Badge, Button, Input, Textarea } from '@/components/ui'
import { useBookBible } from '@/composables/useBookBible'
import type { BookBibleContent, BibleCharacter, BibleSetting } from '@/api/wholeBook'

const props = defineProps<{ bookId: number }>()

const emit = defineEmits<{
  (e: 'error', err: unknown): void
  (e: 'applied'): void
}>()

const { bible, loading, generating, saving, confirming, applying, restore, generate, edit, confirm, applyBible } =
  useBookBible(props.bookId)

const hint = ref('')
const tab = ref<'overview' | 'characters' | 'settings'>('overview')
const reportOpen = ref(false)

onMounted(async () => {
  try {
    await restore()
  } catch (err) {
    emit('error', err)
  }
})

const statusLabel: Record<string, string> = {
  GENERATING: '生成中',
  DRAFT: '草稿',
  CONFIRMED: '已确认',
  FAILED: '失败',
}

const isDraft = computed(() => bible.value?.status === 'DRAFT')
const confirmedNotApplied = computed(() => bible.value?.status === 'CONFIRMED')
const applied = computed(() => !!bible.value?.appliedReport)

/** 编辑缓冲：进入草稿编辑时从 content 展开，保存时整体提交。 */
const form = reactive({
  synopsis: '',
  worldSetting: '',
  mainPlot: '',
  endingDirection: '',
  characters: [] as BibleCharacter[],
  settings: [] as BibleSetting[],
})

let formSyncedId: string | null = null

/** DRAFT 且未同步过该修订版本时展开到表单（restore/轮询到达 DRAFT 自动触发）。 */
watch(
  () => (bible.value ? `${bible.value.id}:${bible.value.version}:${bible.value.status}` : ''),
  () => syncForm(),
  { immediate: true },
)

function syncForm() {
  if (bible.value && isDraft.value && formSyncedId !== `${bible.value.id}:${bible.value.version}`) {
    const content = bible.value.content
    form.synopsis = content?.synopsis ?? ''
    form.worldSetting = content?.worldSetting ?? ''
    form.mainPlot = content?.mainPlot ?? ''
    form.endingDirection = content?.endingDirection ?? ''
    form.characters = (content?.characters ?? []).map((c) => ({ ...c, relationships: [...(c.relationships ?? [])] }))
    form.settings = (content?.settings ?? []).map((s) => ({ ...s, aliases: [...(s.aliases ?? [])] }))
    formSyncedId = `${bible.value.id}:${bible.value.version}`
  }
}

function currentContent(): BookBibleContent {
  syncForm()
  return {
    synopsis: form.synopsis,
    worldSetting: form.worldSetting,
    mainPlot: form.mainPlot,
    endingDirection: form.endingDirection,
    characters: form.characters,
    settings: form.settings,
  }
}

async function handleGenerate() {
  try {
    formSyncedId = null
    await generate(hint.value || undefined)
    syncForm()
  } catch (err) {
    emit('error', err)
  }
}

async function handleSave() {
  try {
    await edit(currentContent())
    syncForm()
  } catch (err) {
    emit('error', err)
  }
}

async function handleConfirm() {
  try {
    if (isDraft.value) await edit(currentContent())
    await confirm()
  } catch (err) {
    emit('error', err)
  }
}

async function handleApply() {
  try {
    await applyBible()
    reportOpen.value = true
    emit('applied')
  } catch (err) {
    emit('error', err)
  }
}

function addCharacter() {
  syncForm()
  form.characters.push({ name: '', relationships: [] })
}

function removeCharacter(index: number) {
  form.characters.splice(index, 1)
}

function addSetting() {
  syncForm()
  form.settings.push({ entityType: 'WORLD_RULE', title: '', canonical: '', aliases: [] })
}

function removeSetting(index: number) {
  form.settings.splice(index, 1)
}

const knowledgeBaseHref = computed(() => `/knowledgeBase/${props.bookId}`)
</script>

<template>
  <div class="space-y-4" data-bible-panel>
    <!-- 空态：无设定集 -->
    <section v-if="!bible && !loading" class="rounded-lg border border-mist-line bg-paper-surface p-4" data-bible-empty>
      <h3 class="font-book text-sm font-semibold text-ink">设定集</h3>
      <p class="mt-1 text-xs leading-5 text-ink-secondary">
        AI 依据书名与简介生成世界观、主线、结局、人物卡与关系、地点/势力/规则设定；
        你可以编辑后应用——人物落到知识库角色卡、设定落到正典页，并进入后续规划与写作。
      </p>
      <Textarea v-model="hint" :rows="2" class="mt-3" placeholder="补充提示（可选）：题材、基调、必须出现的人物或地点…" data-bible-hint />
      <Button class="mt-3 w-full" variant="default" :loading="generating" data-bible-generate @click="handleGenerate">
        <Wand2 class="size-4" />
        AI 生成设定集
      </Button>
    </section>

    <p v-else-if="loading" class="py-6 text-center text-xs text-ink-secondary">加载中…</p>

    <template v-else-if="bible">
      <!-- 状态头 -->
      <header class="flex flex-wrap items-center gap-2" data-bible-header>
        <Badge>{{ statusLabel[bible.status] ?? bible.status }} · 第 {{ bible.revision }} 版</Badge>
        <span v-if="bible.status === 'GENERATING'" class="text-xs text-ink-secondary">AI 生成中，完成后自动刷新…</span>
        <span v-else-if="bible.status === 'FAILED'" class="text-xs text-cinnabar" data-bible-failed>
          生成失败：{{ bible.failure || '原因未知' }}
        </span>
        <span v-else-if="applied" class="text-xs text-ink-secondary" data-bible-applied>
          已应用到知识库 · <a :href="knowledgeBaseHref" class="text-ink-indigo underline underline-offset-2">查看</a>
        </span>
      </header>

      <!-- 失败重试 -->
      <Button v-if="bible.status === 'FAILED'" variant="outline" size="sm" :loading="generating" data-bible-retry @click="handleGenerate">
        <RefreshCw class="size-3.5" />
        重新生成
      </Button>

      <!-- 生成中占位 -->
      <div v-else-if="bible.status === 'GENERATING'" class="py-8 text-center text-xs text-ink-tertiary" data-bible-generating>
        正在从简介推导世界观、人物与设定…
      </div>

      <!-- 草稿/确认版 -->
      <template v-else>
        <div class="flex flex-wrap gap-1 border-b border-mist-line" role="tablist" aria-label="设定集内容">
          <button
            v-for="t in ([
              { key: 'overview', label: '总览' },
              { key: 'characters', label: `人物（${form.characters.length}）` },
              { key: 'settings', label: `设定（${form.settings.length}）` },
            ] as const)"
            :key="t.key"
            type="button"
            role="tab"
            :aria-selected="tab === t.key"
            :data-bible-tab="t.key"
            :class="[
              'border-b-2 px-3 py-1.5 text-xs font-semibold transition-colors',
              tab === t.key ? 'border-cinnabar text-cinnabar' : 'border-transparent text-ink-secondary hover:text-ink',
            ]"
            @click="tab = t.key"
          >
            {{ t.label }}
          </button>
        </div>

        <!-- 总览 -->
        <section v-show="tab === 'overview'" class="space-y-3" data-bible-overview>
          <label class="block">
            <span class="mb-1 block text-xs font-medium text-ink-secondary">故事简介</span>
            <Textarea v-if="isDraft" v-model="form.synopsis" :rows="2" data-bible-field-synopsis />
            <p v-else class="rounded border border-mist-line bg-paper px-2.5 py-2 text-sm leading-6 text-ink">{{ bible.content?.synopsis || '—' }}</p>
          </label>
          <label class="block">
            <span class="mb-1 block text-xs font-medium text-ink-secondary">世界观</span>
            <Textarea v-if="isDraft" v-model="form.worldSetting" :rows="3" data-bible-field-world />
            <p v-else class="rounded border border-mist-line bg-paper px-2.5 py-2 text-sm leading-6 text-ink">{{ bible.content?.worldSetting || '—' }}</p>
          </label>
          <label class="block">
            <span class="mb-1 block text-xs font-medium text-ink-secondary">主线</span>
            <Textarea v-if="isDraft" v-model="form.mainPlot" :rows="3" data-bible-field-plot />
            <p v-else class="rounded border border-mist-line bg-paper px-2.5 py-2 text-sm leading-6 text-ink">{{ bible.content?.mainPlot || '—' }}</p>
          </label>
          <label class="block">
            <span class="mb-1 block text-xs font-medium text-ink-secondary">结局方向</span>
            <Input v-if="isDraft" v-model="form.endingDirection" data-bible-field-ending />
            <p v-else class="rounded border border-mist-line bg-paper px-2.5 py-2 text-sm leading-6 text-ink">{{ bible.content?.endingDirection || '—' }}</p>
          </label>
        </section>

        <!-- 人物 -->
        <section v-show="tab === 'characters'" class="space-y-2" data-bible-characters>
          <div v-if="isDraft" class="flex justify-end">
            <Button variant="outline" size="sm" data-bible-add-character @click="addCharacter">追加人物</Button>
          </div>
          <article
            v-for="(character, index) in form.characters"
            :key="character.bibleKey ?? `${character.name}-${index}`"
            class="rounded-lg border border-mist-line bg-paper-surface p-3"
            :data-bible-character="index"
          >
            <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">姓名</span>
                <Input v-if="isDraft" v-model="character.name" data-bible-character-name />
                <p v-else class="text-sm text-ink">{{ character.name }}</p>
              </label>
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">定位</span>
                <Input v-if="isDraft" v-model="character.role" />
                <p v-else class="text-sm text-ink">{{ character.role || '—' }}</p>
              </label>
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">年龄</span>
                <input
                  v-if="isDraft"
                  v-model.number="character.age"
                  type="number"
                  inputmode="numeric"
                  class="h-8 w-full rounded border border-mist-line bg-paper px-2.5 text-sm text-ink"
                  data-bible-character-age
                />
                <p v-else class="text-sm text-ink">{{ character.age ?? '—' }}</p>
              </label>
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">职业</span>
                <Input v-if="isDraft" v-model="character.occupation" />
                <p v-else class="text-sm text-ink">{{ character.occupation || '—' }}</p>
              </label>
            </div>
            <div class="mt-2 space-y-1.5">
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">性格</span>
                <Input v-if="isDraft" v-model="character.personality" />
                <p v-else class="text-xs leading-5 text-ink-secondary">{{ character.personality || '—' }}</p>
              </label>
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">目标</span>
                <Input v-if="isDraft" v-model="character.goals" />
                <p v-else class="text-xs leading-5 text-ink-secondary">{{ character.goals || '—' }}</p>
              </label>
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">人物弧光</span>
                <Input v-if="isDraft" v-model="character.arc" />
                <p v-else class="text-xs leading-5 text-ink-secondary">{{ character.arc || '—' }}</p>
              </label>
            </div>
            <Button v-if="isDraft" variant="ghost" size="sm" class="mt-1.5" :data-bible-remove-character="index" @click="removeCharacter(index)">
              删除
            </Button>
          </article>
          <p v-if="!form.characters.length" class="py-4 text-center text-xs text-ink-tertiary">暂无人物</p>
        </section>

        <!-- 设定 -->
        <section v-show="tab === 'settings'" class="space-y-2" data-bible-settings>
          <div v-if="isDraft" class="flex justify-end">
            <Button variant="outline" size="sm" data-bible-add-setting @click="addSetting">追加分卷条目</Button>
          </div>
          <article
            v-for="(setting, index) in form.settings"
            :key="setting.bibleKey ?? `${setting.title}-${index}`"
            class="rounded-lg border border-mist-line bg-paper-surface p-3"
            :data-bible-setting="index"
          >
            <div class="grid grid-cols-[7rem_1fr] gap-2">
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">类型</span>
                <select
                  v-if="isDraft"
                  v-model="setting.entityType"
                  class="h-8 w-full rounded border border-mist-line bg-paper px-2 text-sm text-ink"
                >
                  <option value="LOCATION">地点</option>
                  <option value="FACTION">势力</option>
                  <option value="ITEM">物品</option>
                  <option value="WORLD_RULE">世界规则</option>
                </select>
                <p v-else class="text-sm text-ink">{{ setting.entityType === 'LOCATION' ? '地点' : setting.entityType === 'FACTION' ? '势力' : setting.entityType === 'ITEM' ? '物品' : '世界规则' }}</p>
              </label>
              <label class="block">
                <span class="mb-0.5 block text-caption text-ink-secondary">标题</span>
                <Input v-if="isDraft" v-model="setting.title" data-bible-setting-title />
                <p v-else class="text-sm font-semibold text-ink">{{ setting.title }}</p>
              </label>
            </div>
            <label class="mt-2 block">
              <span class="mb-0.5 block text-caption text-ink-secondary">正式描述（正典）</span>
              <Textarea v-if="isDraft" v-model="setting.canonical" :rows="2" />
              <p v-else class="text-xs leading-5 text-ink-secondary">{{ setting.canonical || '—' }}</p>
            </label>
            <Button v-if="isDraft" variant="ghost" size="sm" class="mt-1.5" :data-bible-remove-setting="index" @click="removeSetting(index)">
              删除
            </Button>
          </article>
          <p v-if="!form.settings.length" class="py-4 text-center text-xs text-ink-tertiary">暂无设定</p>
        </section>

        <!-- 操作 -->
        <div v-if="isDraft" class="flex gap-2" data-bible-actions>
          <Button variant="outline" class="flex-1" :loading="saving" data-bible-save @click="handleSave">
            保存修改
          </Button>
          <Button variant="default" class="flex-1" :loading="confirming" data-bible-confirm @click="handleConfirm">
            <Check class="size-4" />
            确认设定集
          </Button>
        </div>
        <div v-else-if="confirmedNotApplied" class="flex gap-2" data-bible-apply-row>
          <Button variant="default" class="flex-1" :loading="applying" data-bible-apply @click="handleApply">
            <BookMarked class="size-4" />
            应用到知识库与作品
          </Button>
        </div>

        <!-- 应用回执 -->
        <section v-if="bible.appliedReport && reportOpen" class="rounded border border-mist-line bg-paper/60 p-3" data-bible-report>
          <h4 class="text-xs font-semibold text-ink">应用回执</h4>
          <p class="mt-1 text-xs leading-5 text-ink-secondary">
            角色卡：新建 {{ bible.appliedReport.createdCharacters }} / 更新 {{ bible.appliedReport.updatedCharacters }} / 跳过 {{ bible.appliedReport.skippedCharacters }}；
            正典页：新建 {{ bible.appliedReport.createdPages }} / 更新 {{ bible.appliedReport.updatedPages }}；
            世界观：{{ bible.appliedReport.worldSettingApplied ? '已写入' : '未覆盖' }}
          </p>
          <ul v-if="bible.appliedReport.conflicts.length" class="mt-1 list-disc space-y-0.5 pl-4 text-caption leading-4 text-cinnabar">
            <li v-for="(item, index) in bible.appliedReport.conflicts" :key="index">{{ item }}</li>
          </ul>
          <p class="mt-1 text-caption text-ink-tertiary">
            落地后的日常编辑以知识库为准；同名角色/页面不会覆盖你已填的内容。
          </p>
        </section>
      </template>
    </template>
  </div>
</template>
