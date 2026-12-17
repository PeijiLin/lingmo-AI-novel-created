<script setup lang="ts">
/**
 * 知识库详情（规范 4.2：角色 / 世界观 / 素材）
 * 角色卡建、改、删 + 世界观素材入库（供 AI 续写检索）。
 */
import { onBeforeUnmount, onMounted, reactive, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { PenLine, Plus, RefreshCw, Trash } from 'lucide-vue-next'
import { Button, Card, Dialog, Input, PageHeader, Skeleton, Tabs, TabsList, TabsPane, TabsTrigger, Textarea } from '@/components/ui'
import WikiPanel from '@/components/base/WikiPanel.vue'
import GraphPanel from '@/components/base/GraphPanel.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { explainAiError } from '@/utils/aiError'
import {
  addKnowledgeBase,
  createCharacterCard,
  deleteCharacterCard,
  listCharacterCards,
  listCharacterRelationships,
  listKbSources,
  pageKnowledgeBase,
  queryKbCapability,
  removeKbSource,
  updateCharacterCard,
  uploadKbContent,
  type KbCapability,
} from '@/api/knowledge'
import type { CharacterCardVo, CharacterRelationship, KbSourceVo } from '@/api/types'
import { isEmbeddingReady } from '@/utils/kbCapability'

const route = useRoute()
const router = useRouter()
const toast = useToast()

const bookId = Number(route.params.id)
/** T10 知识单入口：角色卡 / 世界观素材 / 正典 / 关系谱四页签（正典与关系谱内嵌面板不再整页跳走） */
const activeKbTab = ref('characters')
const characters = ref<CharacterCardVo[]>([])
const loading = ref(false)
const charactersError = ref<string | null>(null)
const kbId = ref<number | null>(null)
const relations = ref<CharacterRelationship[]>([])

/* ---------------- 角色卡 ---------------- */

interface RelationRow {
  toCharacterId: number | null
  relationshipType: string
  description: string
  intensity: string
}

interface CardForm {
  open: boolean
  id: number
  name: string
  age: string
  gender: string
  occupation: string
  personality: string
  background: string
  goals: string
  weaknesses: string
  relationships: RelationRow[]
}

const emptyForm: Omit<CardForm, 'open' | 'id'> = {
  name: '',
  age: '',
  gender: '',
  occupation: '',
  personality: '',
  background: '',
  goals: '',
  weaknesses: '',
  relationships: [],
}

const editor = reactive<CardForm>({ open: false, id: 0, ...emptyForm })
const saving = ref(false)

function openCreate() {
  Object.assign(editor, { open: true, id: 0 }, emptyForm, { relationships: [] })
}

async function openEdit(card: CharacterCardVo) {
  Object.assign(editor, {
    open: true,
    id: card.id ?? 0,
    name: card.name ?? '',
    age: card.age == null ? '' : String(card.age),
    gender: card.gender ?? '',
    occupation: card.occupation ?? '',
    personality: card.personality ?? '',
    background: card.background ?? '',
    goals: card.goals ?? '',
    weaknesses: card.weaknesses ?? '',
    relationships: [],
  })
  try {
    const all = await listCharacterRelationships(bookId)
    editor.relationships = all
      .filter((rel) => rel.fromCharacterId === card.id)
      .map((rel) => ({
        toCharacterId: rel.toCharacterId ?? null,
        relationshipType: rel.relationshipType ?? rel.relationType ?? '',
        description: rel.description ?? '',
        intensity: rel.intensity == null ? '' : String(rel.intensity),
      }))
  } catch {
    // 关系加载失败不阻塞卡片编辑
  }
}

function addRelationship() {
  editor.relationships.push({ toCharacterId: null, relationshipType: '', description: '', intensity: '' })
}

function removeRelationship(index: number) {
  editor.relationships.splice(index, 1)
}

function relationsOf(card: CharacterCardVo) {
  return relations.value.filter((rel) => rel.fromCharacterId === card.id)
}

function relationshipText(rel: CharacterRelationship) {
  const target = characters.value.find((c) => c.id === rel.toCharacterId)
  return `${target?.name ?? '角色'}（${rel.relationshipType ?? rel.relationType ?? '相关'}）`
}

function payload() {
  return {
    name: editor.name.trim(),
    age: editor.age ? Number(editor.age) : undefined,
    gender: editor.gender.trim() || undefined,
    occupation: editor.occupation.trim() || undefined,
    personality: editor.personality.trim() || undefined,
    background: editor.background.trim() || undefined,
    goals: editor.goals.trim() || undefined,
    weaknesses: editor.weaknesses.trim() || undefined,
    relationships: editor.relationships
      .filter((rel) => rel.toCharacterId != null && rel.toCharacterId !== editor.id)
      .map((rel) => ({
        toCharacterId: Number(rel.toCharacterId),
        relationshipType: rel.relationshipType.trim() || '相关',
        description: rel.description.trim() || undefined,
        intensity: rel.intensity ? Number(rel.intensity) : undefined,
      })),
  }
}

async function loadCharacters() {
  loading.value = true
  charactersError.value = null
  try {
    characters.value = (await listCharacterCards(bookId)) ?? []
    try {
      relations.value = (await listCharacterRelationships(bookId)) ?? []
    } catch {
      relations.value = []
    }
  } catch (err) {
    charactersError.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('角色卡加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

async function saveCard() {
  if (!editor.name.trim()) {
    toast.warning('请填写角色名')
    return
  }
  saving.value = true
  try {
    if (editor.id) {
      await updateCharacterCard({ ...payload(), id: editor.id, bookId })
      toast.success('角色卡已更新')
    } else {
      await createCharacterCard({ ...payload(), bookId })
      toast.success('角色卡已建立')
    }
    editor.open = false
    await loadCharacters()
  } catch (err) {
    toast.error('保存失败', err instanceof Error ? err.message : undefined)
  } finally {
    saving.value = false
  }
}

/* ---------------- 延迟提交删除队列（5 秒内可撤销；卸载 / pagehide 立即提交） ---------------- */

interface PendingDelete {
  key: string
  kind: 'card' | 'source'
  id: number
  index: number
  card?: CharacterCardVo
  source?: KbSourceVo
  timer: ReturnType<typeof setTimeout>
}

const pendingDeletes = new Map<string, PendingDelete>()

function restorePending(entry: PendingDelete) {
  if (entry.kind === 'card' && entry.card) {
    const idx = characters.value.findIndex((c) => c.id === entry.card!.id)
    if (idx === -1) {
      characters.value.splice(Math.min(entry.index, characters.value.length), 0, entry.card)
    }
  } else if (entry.kind === 'source' && entry.source) {
    const idx = sources.value.findIndex((s) => s.id === entry.source!.id)
    if (idx === -1) {
      sources.value.splice(Math.min(entry.index, sources.value.length), 0, entry.source)
    }
  }
}

async function commitDelete(entry: PendingDelete) {
  try {
    if (entry.kind === 'card') await deleteCharacterCard(entry.id)
    else await removeKbSource(entry.id)
  } catch (err) {
    restorePending(entry)
    toast.error('删除失败', err instanceof Error ? err.message : undefined)
  }
}

function undoPending(key: string) {
  const entry = pendingDeletes.get(key)
  if (!entry) return
  clearTimeout(entry.timer)
  pendingDeletes.delete(key)
  restorePending(entry)
  toast.success('已撤销删除')
}

function scheduleDelete(entry: PendingDelete) {
  entry.timer = setTimeout(() => {
    if (!pendingDeletes.has(entry.key)) return
    pendingDeletes.delete(entry.key)
    void commitDelete(entry)
  }, 5000)
  pendingDeletes.set(entry.key, entry)
  toast.undo('已删除', () => undoPending(entry.key), '5 秒内可撤销')
}

function flushAllDeletes() {
  for (const entry of pendingDeletes.values()) {
    clearTimeout(entry.timer)
    void commitDelete(entry)
  }
  pendingDeletes.clear()
}

function onPageHide() {
  flushAllDeletes()
}

onBeforeUnmount(() => {
  window.removeEventListener('pagehide', onPageHide)
  flushAllDeletes()
})

function removeCard(id: number) {
  const index = characters.value.findIndex((c) => c.id === id)
  if (index === -1) return
  const [card] = characters.value.splice(index, 1)
  scheduleDelete({ key: `card:${id}`, kind: 'card', id, index, card, timer: 0 as unknown as ReturnType<typeof setTimeout> })
}

/* ---------------- 世界观素材 ---------------- */

const material = ref('')
const uploading = ref(false)
const sources = ref<KbSourceVo[]>([])
const sourcesError = ref<string | null>(null)

/* ---------------- AI 能力探测（QA #10：未配置时前置置灰，不等到报错） ---------------- */

const aiCapability = ref<KbCapability | null>(null)
/** 探测失败保持可用（fail-open）：辅助端点挂掉不能禁掉主流程 */
const embeddingReady = computed(() => isEmbeddingReady(aiCapability.value))

async function loadCapability() {
  try {
    aiCapability.value = await queryKbCapability()
  } catch {
    aiCapability.value = null
  }
}

async function loadSources() {
  sourcesError.value = null
  try {
    sources.value = (await listKbSources(bookId)) ?? []
  } catch (err) {
    sources.value = []
    sourcesError.value = err instanceof Error ? err.message : '请稍后重试'
  }
}

function removeSource(source: KbSourceVo) {
  if (!source.id) return
  const index = sources.value.findIndex((s) => s.id === source.id)
  if (index === -1) return
  const [removed] = sources.value.splice(index, 1)
  scheduleDelete({
    key: `source:${source.id}`,
    kind: 'source',
    id: source.id,
    index,
    source: removed,
    timer: 0 as unknown as ReturnType<typeof setTimeout>,
  })
}

function kindText(kind?: string) {
  if (kind === 'UPLOAD') return '文件'
  if (kind === 'URL') return '链接'
  return '文本'
}

function statusText(status?: string) {
  if (status === 'READY') return '已入库'
  if (status === 'FAILED') return '解析失败'
  if (status === 'PARSING') return '解析中'
  return status ?? '-'
}

async function ensureKb(): Promise<number | null> {
  if (kbId.value) return kbId.value
  try {
    const page = await pageKnowledgeBase({ pageNum: 1, pageSize: 1, bookId })
    if (page.records?.length && page.records[0].id) {
      kbId.value = page.records[0].id
      return kbId.value
    }
    const created = await addKnowledgeBase({ bookId, name: '作品知识库', description: '' })
    kbId.value = created || null
    return kbId.value
  } catch {
    return null
  }
}

async function submitMaterial() {
  const text = material.value.trim()
  if (!text) {
    toast.warning('先写一段世界观 / 素材')
    return
  }
  if (!embeddingReady.value) {
    toast.warning('Embedding 服务未配置，入库暂不可用', '素材可先留在这里，待管理员配置后再入库')
    return
  }
  uploading.value = true
  try {
    const id = await ensureKb()
    if (!id) {
      toast.warning('知识库初始化失败，请稍后重试')
      return
    }
    await uploadKbContent(id, text)
    toast.success('素材已入库')
    material.value = ''
    await loadSources()
  } catch (err) {
    toast.error('上传失败', explainAiError(err) ?? (err instanceof Error ? err.message : undefined))
  } finally {
    uploading.value = false
  }
}

function refreshAll() {
  void loadCapability()
  void loadCharacters()
  void ensureKb().then(() => loadSources())
}

onMounted(async () => {
  window.addEventListener('pagehide', onPageHide)
  void loadCapability()
  await loadCharacters()
  await ensureKb()
  await loadSources()
})
</script>

<template>
  <div>
    <PageHeader title="知识库" description="角色卡与世界观素材，供 AI 续写时检索。">
      <template #actions>
        <Button variant="ghost" size="icon-sm" aria-label="刷新" title="刷新" :loading="loading" @click="refreshAll">
          <RefreshCw class="size-4" />
        </Button>
        <Button v-if="activeKbTab === 'characters'" variant="default" size="sm" @click="openCreate">
          <Plus class="size-3.5" />
          新建角色卡
        </Button>
      </template>
    </PageHeader>

    <Tabs v-model="activeKbTab" class="mt-5">
      <TabsList>
        <TabsTrigger value="characters">角色卡</TabsTrigger>
        <TabsTrigger value="materials">世界观素材</TabsTrigger>
        <TabsTrigger value="wiki">正典</TabsTrigger>
        <TabsTrigger value="graph">关系谱</TabsTrigger>
      </TabsList>

      <!-- 角色卡 -->
      <TabsPane value="characters">
        <section class="mt-5" aria-label="角色卡">
      <div v-if="loading" class="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
        <Skeleton v-for="i in 3" :key="i" class="h-40 rounded-lg" />
      </div>
      <InkError
        v-else-if="charactersError"
        class="mt-3"
        title="角色卡加载失败"
        :description="charactersError"
        @retry="loadCharacters"
      />
      <InkEmpty
        v-else-if="characters.length === 0"
        class="mt-3"
        title="还没有角色。为你的主角立一张卡。"
      >
        <template #action>
          <Button variant="outline" size="sm" @click="openCreate">
            <Plus class="size-3.5" />
            新建角色卡
          </Button>
        </template>
      </InkEmpty>
      <div v-else class="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
        <Card v-for="card in characters" :key="card.id" :interactive="false">
          <template #title>{{ card.name }}</template>
          <template #description>
            <template v-if="card.gender">{{ card.gender }}</template>
            <template v-if="card.age"> · {{ card.age }} 岁</template>
            <template v-if="card.occupation"> · {{ card.occupation }}</template>
          </template>
          <template #action>
            <div class="flex items-center gap-1">
              <Button variant="ghost" size="icon-sm" aria-label="编辑角色卡" @click="openEdit(card)">
                <PenLine class="size-3.5" />
              </Button>
              <Button variant="ghost" size="icon-sm" aria-label="删除角色卡" @click="removeCard(card.id!)">
                <Trash class="size-3.5 text-cinnabar" />
              </Button>
            </div>
          </template>
          <div class="space-y-1.5">
            <p v-if="card.personality" class="text-xs text-ink-secondary"><span class="text-ink-tertiary">性格：</span>{{ card.personality }}</p>
            <p v-if="card.goals" class="text-xs text-ink-secondary"><span class="text-ink-tertiary">目标：</span>{{ card.goals }}</p>
            <p v-if="card.weaknesses" class="text-xs text-ink-secondary"><span class="text-ink-tertiary">弱点：</span>{{ card.weaknesses }}</p>
            <p v-if="relationsOf(card).length" class="text-xs text-ink-secondary">
              <span class="text-ink-tertiary">关系：</span>{{ relationsOf(card).slice(0, 2).map(relationshipText).join('、') }}
            </p>
            <p v-if="card.background" class="line-clamp-2 text-xs leading-relaxed text-ink-secondary">
              <span class="text-ink-tertiary">背景：</span>{{ card.background }}
            </p>
          </div>
        </Card>
      </div>
    </section>

      </TabsPane>

      <!-- 世界观素材 -->
      <TabsPane value="materials">
        <section class="mt-5" aria-label="世界观素材">
      <div class="mt-3 rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card">
        <Textarea v-model="material" :rows="3" placeholder="写下一段世界观设定或剧情素材，入库后与 AI 续写时检索…" />
        <p
          v-if="!embeddingReady"
          data-embedding-unavailable
          class="mt-2 text-xs text-cinnabar"
        >
          Embedding 服务未配置，入库暂不可用；素材可先写在上方，待配置后再入库。
        </p>
        <div class="mt-2 flex justify-end">
          <Button variant="outline" size="sm" :loading="uploading" :disabled="!embeddingReady" @click="submitMaterial">入库</Button>
        </div>
      </div>

      <!-- 素材清单（novel_kb_source）：文本块与向量的权威来源 -->
      <div class="mt-4">
        <InkError
          v-if="sourcesError"
          title="素材加载失败"
          :description="sourcesError"
          @retry="loadSources"
        />
        <InkEmpty v-else-if="sources.length === 0" title="还没有入库素材" description="写下一段世界观设定或剧情素材，入库后 AI 续写时会检索。" />
        <template v-else>
          <p class="mb-2 text-caption text-ink-secondary">
            已入库素材 {{ sources.length }} 条；删除素材会同步清理其文本块与检索向量，5 秒内可撤销。
          </p>
          <ul class="divide-y divide-mist-line/60 rounded-lg border border-mist-line bg-paper-surface">
            <li
              v-for="source in sources"
              :key="source.id"
              class="flex items-center justify-between gap-3 px-3 py-2 text-body"
            >
              <div class="min-w-0">
                <p class="truncate text-ink">{{ source.name }}</p>
                <p class="mt-0.5 text-caption text-ink-tertiary">
                  {{ kindText(source.sourceKind) }} · {{ statusText(source.status) }}
                  <template v-if="source.createdAt"> · {{ source.createdAt.slice(0, 10) }}</template>
                </p>
              </div>
              <Button
                variant="ghost"
                size="icon-sm"
                :aria-label="`删除素材 ${source.name}`"
                @click="removeSource(source)"
              >
                <Trash class="size-3.5 text-cinnabar" />
              </Button>
            </li>
          </ul>
        </template>
      </div>
    </section>

      </TabsPane>

      <!-- 正典（内嵌面板，与创作台抽屉共用同一组件） -->
      <TabsPane value="wiki">
        <div class="mt-4 h-[34rem] overflow-hidden rounded-lg border border-mist-line">
          <WikiPanel :book-id="bookId" />
        </div>
      </TabsPane>

      <!-- 关系谱（内嵌面板） -->
      <TabsPane value="graph">
        <div class="mt-4 h-[36rem] overflow-hidden rounded-lg border border-mist-line">
          <GraphPanel :book-id="bookId" />
        </div>
      </TabsPane>
    </Tabs>

    <!-- 角色卡编辑 -->
    <Dialog
      :open="editor.open"
      :title="editor.id ? '编辑角色卡' : '新建角色卡'"
      width="lg"
      @update:open="(v) => !v && (editor.open = false)"
    >
      <form class="grid grid-cols-1 gap-3 sm:grid-cols-2" @submit.prevent="saveCard">
        <label class="block">
          <span class="mb-1 block text-xs text-ink-secondary">姓名</span>
          <Input v-model="editor.name" placeholder="角色名" />
        </label>
        <div class="grid grid-cols-2 gap-3">
          <label class="block">
            <span class="mb-1 block text-xs text-ink-secondary">年龄</span>
            <Input v-model="editor.age" placeholder="如 18" />
          </label>
          <label class="block">
            <span class="mb-1 block text-xs text-ink-secondary">性别</span>
            <Input v-model="editor.gender" placeholder="男 / 女" />
          </label>
        </div>
        <label class="block sm:col-span-2">
          <span class="mb-1 block text-xs text-ink-secondary">职业</span>
          <Input v-model="editor.occupation" placeholder="如 旅人 / 铸钟者" />
        </label>
        <label class="block sm:col-span-2">
          <span class="mb-1 block text-xs text-ink-secondary">性格</span>
          <Input v-model="editor.personality" placeholder="如 外言喻内，护短" />
        </label>
        <label class="block sm:col-span-2">
          <span class="mb-1 block text-xs text-ink-secondary">背景</span>
          <Textarea v-model="editor.background" :rows="2" placeholder="人物背景…" />
        </label>
        <label class="block sm:col-span-2">
          <span class="mb-1 block text-xs text-ink-secondary">目标 / 弱点</span>
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <Input v-model="editor.goals" placeholder="目标" />
            <Input v-model="editor.weaknesses" placeholder="弱点" />
          </div>
        </label>
        <div class="sm:col-span-2">
          <div class="flex items-center justify-between">
            <span class="text-xs text-ink-secondary">角色关系</span>
            <button type="button" class="text-xs text-ink-secondary hover:text-ink" @click="addRelationship">
              + 添加关系
            </button>
          </div>
          <p v-if="characters.filter((c) => c.id !== editor.id).length === 0" class="mt-1 text-xs text-ink-tertiary">
            先建立另一个角色，才能设置关系。
          </p>
          <div
            v-for="(rel, index) in editor.relationships"
            :key="index"
            class="mt-2 grid grid-cols-1 gap-2 rounded-md border border-mist-line/60 bg-paper-surface/60 p-2 sm:grid-cols-12"
          >
            <select
              v-model="rel.toCharacterId"
              class="h-9 w-full rounded-md border border-mist-line bg-paper-surface px-2 text-sm text-ink outline-none focus:ring-1 focus:ring-ink/20 sm:col-span-3"
            >
              <option :value="null">选择角色</option>
              <option v-for="c in characters.filter((c) => c.id !== editor.id)" :key="c.id" :value="c.id">
                {{ c.name }}
              </option>
            </select>
            <Input v-model="rel.relationshipType" class="sm:col-span-3" placeholder="关系：师徒 / 宿敌" />
            <Input v-model="rel.description" class="sm:col-span-4" placeholder="说明（可选）" />
            <Input v-model="rel.intensity" class="sm:col-span-1" placeholder="强度" />
            <button type="button" class="text-left text-xs text-cinnabar hover:underline sm:col-span-1" @click="removeRelationship(index)">
              删除
            </button>
          </div>
          <p class="mt-1 text-xs text-ink-tertiary">
            关系会写入正典账本，并按当前章注入 Writer / Critic；关系变化须由剧情推进，模型不得自行新增。
          </p>
        </div>
      </form>
      <template #footer>
        <Button variant="ghost" @click="editor.open = false">取消</Button>
        <Button variant="default" :loading="saving" @click="saveCard">保存</Button>
      </template>
    </Dialog>
  </div>
</template>