<script lang="ts">
import { listMyModelConfigs as fetchModelConfigsOnce } from '@/api/user'
import type { UserModelConfigVo as SharedConfigVo } from '@/api/types'

/**
 * 模块级在途请求共享：开发环境重挂载/多实例并发时只发一发列表请求，
 * 且同一在途请求失败只提示一次（审计实测同页双「模型配置加载失败」路径）。
 */
let sharedListPromise: Promise<SharedConfigVo[]> | null = null
const toastedLoadPromises = new WeakSet<Promise<SharedConfigVo[]>>()

function fetchModelConfigsShared(): Promise<SharedConfigVo[]> {
  if (!sharedListPromise) {
    const p = fetchModelConfigsOnce()
    sharedListPromise = p
    const clear = () => {
      if (sharedListPromise === p) sharedListPromise = null
    }
    p.then(clear, clear)
  }
  return sharedListPromise
}

function shouldToastLoadError(p: Promise<SharedConfigVo[]>): boolean {
  if (toastedLoadPromises.has(p)) return false
  toastedLoadPromises.add(p)
  return true
}
</script>

<script setup lang="ts">
/**
 * 「我的大模型」：按四档创作模式配置各自的 OpenAI 兼容接口（baseUrl + apiKey + 模型名）。
 * 未配置的档位在创作时回落平台默认模型；API Key 只存服务端密文，本页只见掩码尾号，
 * 编辑时留空即保持已存 Key 不变。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Pencil, RefreshCw, Trash2 } from 'lucide-vue-next'
import { Badge, Button, Card, Dialog, Input, Skeleton } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import {
  deleteMyModelConfig,
  getMyModelStatus,
  saveMyModelConfig,
  testMyModelConfig,
} from '@/api/user'
import type { CreationMode, UserModelConfigVo, UserModelFeatureStatus, UserModelTestResult } from '@/api/types'

const toast = useToast()

interface TierDef {
  mode: CreationMode
  name: string
  desc: string
}

const TIERS: TierDef[] = [
  { mode: 'FAST', name: '快笔', desc: '单链路直写，宜配便宜快速的模型' },
  { mode: 'STANDARD', name: '稳稿', desc: '写作 + 审校回路的日常档' },
  { mode: 'REFINED', name: '精修', desc: '规划 → 落笔 → 审校 → 润色' },
  { mode: 'PRECISE', name: '极致', desc: '双稿并行择优，宜配最强的模型' },
]

interface Preset {
  label: string
  baseUrl: string
  model: string
}

const PRESETS: Preset[] = [
  { label: 'DeepSeek', baseUrl: 'https://api.deepseek.com', model: 'deepseek-chat' },
  { label: 'OpenAI', baseUrl: 'https://api.openai.com/v1', model: 'gpt-4o-mini' },
  { label: '通义千问（兼容模式）', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode', model: 'qwen-plus' },
  { label: 'Kimi（Moonshot）', baseUrl: 'https://api.moonshot.cn/v1', model: 'moonshot-v1-8k' },
  { label: '智谱 GLM', baseUrl: 'https://open.bigmodel.cn/api/paas/v4', model: 'glm-4-flash' },
  { label: 'iFlow 中转', baseUrl: 'https://apis.iflow.cn', model: 'deepseek-v3.2' },
  { label: 'Ollama 本地', baseUrl: 'http://127.0.0.1:11434/v1', model: 'llama3.1' },
]

const loading = ref(true)
/** 加载失败态：与「全部未配置」严格分离，避免失败时伪装成平台默认。 */
const loadFailed = ref(false)
/** 自配能力状态（DEF-03）：未启用时置灰配置入口；回环未放行时隐藏本地模型预设。 */
const featureStatus = ref<UserModelFeatureStatus | null>(null)
const selfConfigEnabled = computed(() => featureStatus.value?.selfConfigEnabled !== false)
const presets = computed(() =>
  featureStatus.value?.allowLoopback
    ? PRESETS
    : PRESETS.filter((p) => !p.baseUrl.includes('127.0.0.1') && !p.baseUrl.includes('localhost')),
)
const configs = ref<UserModelConfigVo[]>(
  TIERS.map((t) => ({ tier: t.mode, configured: false })),
)

const byTier = computed(() => {
  const map = new Map<CreationMode, UserModelConfigVo>()
  for (const item of configs.value) map.set(item.tier, item)
  return map
})

function errorText(err: unknown): string {
  return err instanceof Error ? err.message : '请求失败，请稍后重试'
}

async function load() {
  loading.value = true
  const request = fetchModelConfigsShared()
  // DEF-03：能力状态预检——失败不阻断列表展示（后端保存时仍会拦截）
  getMyModelStatus()
    .then((status) => {
      featureStatus.value = status
    })
    .catch(() => {
      featureStatus.value = null
    })
  try {
    const list = await request
    loadFailed.value = false
    const serverMap = new Map(list.map((i) => [i.tier, i]))
    configs.value = TIERS.map((t) => serverMap.get(t.mode) ?? { tier: t.mode, configured: false })
  } catch (err) {
    loadFailed.value = true
    if (shouldToastLoadError(request)) {
      toast.error('模型配置加载失败', errorText(err))
    }
  } finally {
    loading.value = false
  }
}

onMounted(load)

/* ---------------- 编辑弹窗 ---------------- */

const dialogOpen = ref(false)
const editingTier = ref<CreationMode>('FAST')
const saving = ref(false)
const testing = ref(false)
const testResult = ref<UserModelTestResult | null>(null)
const form = reactive({ baseUrl: '', apiKey: '', model: '' })

const editingDef = computed(() => TIERS.find((t) => t.mode === editingTier.value) ?? TIERS[0])
const editingExisting = computed(() => byTier.value.get(editingTier.value))

function openConfig(mode: CreationMode) {
  // DEF-03：功能未启用时提前拦下，避免用户填完表单才在保存时报错
  if (!selfConfigEnabled.value) {
    toast.warning('自配模型未启用', '服务端未配置加密 Key，请联系管理员开启后再使用')
    return
  }
  editingTier.value = mode
  const existing = byTier.value.get(mode)
  form.baseUrl = existing?.configured ? existing.baseUrl ?? '' : ''
  form.model = existing?.configured ? existing.model ?? '' : ''
  form.apiKey = ''
  testResult.value = null
  dialogOpen.value = true
}

function applyPreset(label: string) {
  const preset = presets.value.find((p) => p.label === label)
  if (!preset) return
  form.baseUrl = preset.baseUrl
  form.model = preset.model
}

async function save() {
  saving.value = true
  try {
    await saveMyModelConfig(editingTier.value, {
      baseUrl: form.baseUrl.trim() || undefined,
      apiKey: form.apiKey || undefined,
      model: form.model.trim() || undefined,
    })
    toast.success('模型配置已保存')
    dialogOpen.value = false
    await load()
  } catch (err) {
    toast.error('保存失败', errorText(err))
  } finally {
    saving.value = false
  }
}

async function testConnection() {
  testing.value = true
  testResult.value = null
  try {
    const result = await testMyModelConfig({
      tier: editingTier.value,
      baseUrl: form.baseUrl.trim() || undefined,
      apiKey: form.apiKey || undefined,
      model: form.model.trim() || undefined,
    })
    testResult.value = result
    if (result.ok) {
      toast.success('连接成功')
    } else {
      toast.error('连接失败', result.message || '请检查接口地址与 Key')
    }
  } catch (err) {
    testResult.value = { ok: false, message: errorText(err) }
    toast.error('连接失败', errorText(err))
  } finally {
    testing.value = false
  }
}

async function removeConfig(mode: CreationMode) {
  try {
    await deleteMyModelConfig(mode)
    toast.success('已删除，该档位恢复平台默认')
    await load()
  } catch (err) {
    toast.error('删除失败', errorText(err))
  }
}
</script>

<template>
  <Card class="mt-4">
    <template #title>我的大模型</template>
    <template #description>
      按创作档位配置你自己的接口（OpenAI 兼容）：密钥加密存储、页面只显示尾号；未配置的档位使用平台默认模型。
    </template>
    <template #action>
      <Button variant="ghost" size="sm" :loading="loading" @click="load">
        <RefreshCw class="size-3.5" />
        刷新
      </Button>
    </template>

    <Skeleton v-if="loading" class="h-28 w-full rounded-lg" />
    <div
      v-else-if="loadFailed"
      class="flex flex-wrap items-center gap-3 rounded-lg border border-mist-line bg-paper px-4 py-3"
      data-model-load-failed
    >
      <p class="min-w-0 flex-1 text-xs leading-5 text-ink-secondary">
        <span class="font-medium text-ink">配置状态未知</span>：加载失败，可能是服务端暂不可用；已保存的配置不会丢失。
      </p>
      <Button variant="outline" size="sm" :loading="loading" @click="load">
        <RefreshCw class="size-3.5" />
        重试
      </Button>
    </div>
    <div v-else class="divide-y divide-mist-line">
      <div
        v-for="tier in TIERS"
        :key="tier.mode"
        class="flex flex-wrap items-center gap-3 py-3 first:pt-0 last:pb-0"
      >
        <div class="min-w-0 flex-1">
          <div class="flex flex-wrap items-center gap-2">
            <span class="font-book text-sm font-semibold text-ink">{{ tier.name }}</span>
            <span class="text-caption tracking-wide text-ink-tertiary">{{ tier.mode }}</span>
            <Badge v-if="byTier.get(tier.mode)?.configured" variant="default">
              {{ byTier.get(tier.mode)?.model || '已配置' }}
              <span v-if="byTier.get(tier.mode)?.apiKeyMasked" class="ml-1 opacity-70">
                {{ byTier.get(tier.mode)?.apiKeyMasked }}
              </span>
            </Badge>
            <Badge v-else variant="mist">平台默认</Badge>
          </div>
          <p class="mt-0.5 text-caption leading-4 text-ink-secondary">
            {{ tier.desc }}
            <span v-if="byTier.get(tier.mode)?.configured" class="text-ink-tertiary">
              · {{ byTier.get(tier.mode)?.baseUrl }}
            </span>
          </p>
        </div>
        <div class="flex shrink-0 items-center gap-1.5">
          <Button
            variant="outline"
            size="sm"
            :data-tier-config="tier.mode"
            @click="openConfig(tier.mode)"
          >
            <Pencil class="size-3.5" />
            {{ byTier.get(tier.mode)?.configured ? '编辑' : '配置' }}
          </Button>
          <Button
            v-if="byTier.get(tier.mode)?.configured"
            variant="ghost"
            size="sm"
            :data-tier-delete="tier.mode"
            aria-label="删除该档位配置"
            @click="removeConfig(tier.mode)"
          >
            <Trash2 class="size-3.5" />
            删除
          </Button>
        </div>
      </div>
    </div>

    <!-- 档位配置弹窗 -->
    <Dialog
      v-model:open="dialogOpen"
      :title="`${editingDef.name}（${editingDef.mode}）模型配置`"
      description="填写 OpenAI 兼容接口地址、API Key 与模型名；Key 留空表示保持已存不变。"
      width="lg"
      content-class="max-h-[85vh] overflow-y-auto"
    >
      <div class="space-y-4 px-5 py-4">
        <div>
          <label class="mb-1.5 block text-xs font-medium text-ink-secondary" for="model-preset">服务商预设</label>
          <select
            id="model-preset"
            aria-label="服务商预设"
            class="h-9 w-full rounded-md border border-mist-line bg-paper-surface px-3 text-sm text-ink transition-colors duration-150 ease-[var(--ease-paper)] hover:border-mist focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
            @change="applyPreset(($event.target as HTMLSelectElement).value)"
          >
            <option value="">手动填写…</option>
            <option v-for="preset in PRESETS" :key="preset.label" :value="preset.label">{{ preset.label }}</option>
          </select>
        </div>
        <div>
          <label class="mb-1.5 block text-xs font-medium text-ink-secondary" for="model-base-url">接口地址</label>
          <Input
            id="model-base-url"
            v-model="form.baseUrl"
            aria-label="接口地址"
            placeholder="https://api.deepseek.com（OpenAI 兼容，不带末尾斜杠）"
          />
        </div>
        <div>
          <label class="mb-1.5 block text-xs font-medium text-ink-secondary" for="model-api-key">API Key</label>
          <Input
            id="model-api-key"
            v-model="form.apiKey"
            type="password"
            aria-label="API Key"
            autocomplete="off"
            :placeholder="editingExisting?.configured ? `已保存 ${editingExisting.apiKeyMasked ?? ''}，留空不变更` : 'sk-…'"
          />
        </div>
        <div>
          <label class="mb-1.5 block text-xs font-medium text-ink-secondary" for="model-name">模型名</label>
          <Input
            id="model-name"
            v-model="form.model"
            aria-label="模型名"
            placeholder="如 deepseek-chat / qwen-plus / llama3.1"
          />
        </div>
        <p
          v-if="testResult"
          class="text-xs"
          :class="testResult.ok ? 'text-ink-indigo' : 'text-cinnabar'"
          data-model-test-result
        >
          <template v-if="testResult.ok">
            连接成功{{ testResult.latencyMs != null ? `（${testResult.latencyMs}ms）` : '' }}，可以保存了。
          </template>
          <template v-else>
            连接失败：{{ testResult.message || '请检查接口地址、Key 与模型名' }}
          </template>
        </p>
      </div>
      <template #footer>
        <Button variant="outline" :loading="testing" @click="testConnection">测试连接</Button>
        <Button variant="ghost" @click="dialogOpen = false">取消</Button>
        <Button variant="default" :loading="saving" @click="save">保存</Button>
      </template>
    </Dialog>
  </Card>
</template>
