<script setup lang="ts">
/**
 * 个人主页（规范 4.2：执笔者档案）
 * 三段式：用户卡（头像/昵称/性别/注册时间）→ 数据统计（作品/在读/余额）→ 作者档案（笔名/联系/邀请码）。
 * 作者档案未开档时给出「开设档案」引导；创建作品亦会自动开档（后端 resolveByUserId）。
 */
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import {
  Camera,
  Coins,
  Copy,
  Feather,
  KeyRound,
  Library,
  Mail,
  MessageCircle,
  PenLine,
  Phone,
  Pencil,
  RefreshCw,
  Ticket,
} from 'lucide-vue-next'
import AppShell from '@/layouts/AppShell.vue'
import MyModelConfigCard from '@/components/base/MyModelConfigCard.vue'
import { Badge, Button, Card, Combobox, Dialog, Input, Select, Skeleton } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { listAuthorBooks } from '@/api/books'
import {
  changeMyPassword,
  deleteMyAccount,
  getMyAuthorProfile,
  getMyProfile,
  updateMyAuthorProfile,
  updateMyProfile,
  uploadAvatar,
} from '@/api/user'
import { listMyBookProgress } from '@/api/progress'
import type { AuthorProfileVo, ContinueReadingVo, UserProfileVo } from '@/api/types'
import { parseReadingProgress, READ_PROGRESS_KEY } from '@/utils/readingProgress'
import { parseFinished, FINISHED_BOOKS_KEY } from '@/utils/readingFinish'
import { countUnfinishedReading, mergeContinueReading } from '@/utils/bookshelf'
import {
  validateAuthorForm,
  validatePasswordChangeForm,
  validateProfileForm,
  type FieldError,
} from '@/utils/formValidation'

const toast = useToast()
const { store, logout } = useAuth()

/* ---------------- 加载 ---------------- */

const profile = ref<UserProfileVo | null>(null)
const author = ref<AuthorProfileVo | null>(null)
const loading = ref(false)

const displayName = computed(
  () => profile.value?.nickName?.trim() || profile.value?.username || '未命名读者',
)
const avatarChar = computed(() => displayName.value.trim().charAt(0) || '客')
const sexText = computed(() =>
  profile.value?.userSex === 0 ? '男' : profile.value?.userSex === 1 ? '女' : '性别未设',
)
const directionText = computed(() =>
  author.value?.workDirection?.trim() || '方向未设',
)

/**
 * 在读数：云端进度与本地账本合并后的未读完书目数（与书架页「继续阅读」同源；
 * 云端拉取失败时回退本地账本，保证统计不因网络抖动归零）。
 */
const readingCount = ref(0)

async function loadReadingCount() {
  try {
    const local = parseReadingProgress(localStorage.getItem(READ_PROGRESS_KEY) || '{}')
    const finished = parseFinished(localStorage.getItem(FINISHED_BOOKS_KEY))
    let cloud: ContinueReadingVo[] = []
    try {
      cloud = await listMyBookProgress()
    } catch {
      cloud = []
    }
    readingCount.value = countUnfinishedReading(mergeContinueReading(cloud, local, finished))
  } catch {
    readingCount.value = 0
  }
}

async function loadAll() {
  loading.value = true
  try {
    // 用户资料与作者档案并行；作品数仅作统计（失败不阻塞主页）
    const [me, myAuthor] = await Promise.all([
      getMyProfile(),
      getMyAuthorProfile().catch(() => null),
    ])
    profile.value = me
    author.value = myAuthor ?? null
    void loadReadingCount()
    if (store.userId) {
      listAuthorBooks(store.userId)
        .then((books) => {
          worksCount.value = (books ?? []).length
          // T14：成本账本是书级的，余额区入口落到首本书的治理页
          firstBookId.value = books?.[0]?.id ?? null
        })
        .catch(() => undefined)
    }
  } catch (err) {
    toast.error('个人资料加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

const worksCount = ref(0)
/** 成本账本入口的落点（首本书 id；无作品时为空，模板只显示说明） */
const firstBookId = ref<number | null>(null)

onMounted(loadAll)

/** 后端日期兼容（ISO 字符串 / 时间戳），个人主页仅展示到日 */
function formatDate(v?: string | number | null): string {
  if (v == null || v === '') return '—'
  const d = typeof v === 'number' ? new Date(v) : new Date(String(v).replace(' ', 'T'))
  if (Number.isNaN(d.getTime())) return String(v)
  const mm = String(d.getMonth() + 1).padStart(2, '0')
  const dd = String(d.getDate()).padStart(2, '0')
  return `${d.getFullYear()}-${mm}-${dd}`
}

/* ---------------- 用户资料编辑 ---------------- */

const profileOpen = ref(false)
const profileSaving = ref(false)
const profileForm = reactive({ nickName: '', userSex: '' })
const profileErrors = ref<FieldError[]>([])
const profileSummary = ref<HTMLElement | null>(null)

function errorFor(errors: FieldError[], field: string): string | undefined {
  return errors.find((e) => e.field === field)?.message
}

const profileNicknameError = computed(() => errorFor(profileErrors.value, 'nickName'))
const authorPenNameError = computed(() => errorFor(authorErrors.value, 'penName'))
const authorEmailError = computed(() => errorFor(authorErrors.value, 'email'))
const authorPhoneError = computed(() => errorFor(authorErrors.value, 'telPhone'))

function onProfileBlur(field: string) {
  const errs = validateProfileForm(profileForm)
  profileErrors.value = errs.filter((e) => e.field === field)
}

async function focusSummary(getRef: () => HTMLElement | null) {
  await nextTick()
  getRef()?.focus()
}

function openProfileEdit() {
  profileForm.nickName = profile.value?.nickName ?? profile.value?.username ?? ''
  profileForm.userSex =
    profile.value?.userSex === 0 || profile.value?.userSex === 1 ? String(profile.value.userSex) : ''
  profileErrors.value = []
  profileOpen.value = true
}

async function saveProfile() {
  profileErrors.value = validateProfileForm(profileForm)
  if (profileErrors.value.length) {
    await focusSummary(() => profileSummary.value)
    return
  }
  const name = profileForm.nickName.trim()
  profileSaving.value = true
  try {
    profile.value = await updateMyProfile({
      nickName: name,
      // 空串 = 未设置（后端 null 表示不变更，此处语义为保持未设置）
      userSex: profileForm.userSex === '' ? undefined : Number(profileForm.userSex),
    })
    profileOpen.value = false
    toast.success('资料已更新')
  } catch (err) {
    toast.error('资料更新失败', err instanceof Error ? err.message : undefined)
  } finally {
    profileSaving.value = false
  }
}

/* ---------------- 修改密码（A6，仅登录态） ---------------- */

const passwordOpen = ref(false)
const passwordSaving = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', checkPassword: '' })
const passwordErrors = ref<FieldError[]>([])
const passwordSummary = ref<HTMLElement | null>(null)

const passwordOldError = computed(() => errorFor(passwordErrors.value, 'oldPassword'))
const passwordNewError = computed(() => errorFor(passwordErrors.value, 'newPassword'))
const passwordCheckError = computed(() => errorFor(passwordErrors.value, 'checkPassword'))

function openPasswordChange() {
  passwordForm.oldPassword = ''
  passwordForm.newPassword = ''
  passwordForm.checkPassword = ''
  passwordErrors.value = []
  passwordOpen.value = true
}

async function savePassword() {
  passwordErrors.value = validatePasswordChangeForm(passwordForm)
  if (passwordErrors.value.length) {
    await focusSummary(() => passwordSummary.value)
    return
  }
  passwordSaving.value = true
  try {
    await changeMyPassword({ ...passwordForm })
    passwordOpen.value = false
    toast.success('密码已修改，请重新登录', '服务端已撤销全部登录令牌，所有设备均已下线')
    // 服务端已撤销全部 Refresh Token：本机会话一并登出，避免拿着将失效的令牌继续操作
    await logout()
  } catch (err) {
    toast.error('修改密码失败', err instanceof Error ? err.message : undefined)
  } finally {
    passwordSaving.value = false
  }
}

/* ---------------- 头像上传（C5） ---------------- */

const avatarInputRef = ref<HTMLInputElement | null>(null)
const avatarUploading = ref(false)

function pickAvatar() {
  avatarInputRef.value?.click()
}

async function onAvatarChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (file.size > 2 * 1024 * 1024) {
    toast.error('头像上传失败', '头像大小不能超过 2MB')
    return
  }
  if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
    toast.error('头像上传失败', '头像仅支持 jpg、png、webp 格式')
    return
  }
  avatarUploading.value = true
  try {
    profile.value = await uploadAvatar(file)
    toast.success('头像已更新')
  } catch (err) {
    toast.error('头像上传失败', err instanceof Error ? err.message : undefined)
  } finally {
    avatarUploading.value = false
  }
}

/* ---------------- 注销账号（C5，匿名化） ---------------- */

const deleteOpen = ref(false)
const deletePassword = ref('')
const deletingAccount = ref(false)

function openDeleteAccount() {
  deletePassword.value = ''
  deleteOpen.value = true
}

async function confirmDeleteAccount() {
  if (!deletePassword.value.trim()) {
    toast.warning('请输入当前密码')
    return
  }
  deletingAccount.value = true
  try {
    await deleteMyAccount(deletePassword.value)
    deleteOpen.value = false
    toast.success('账号已注销', '你的资料已匿名化，愿纸墨常伴')
    await logout()
  } catch (err) {
    toast.error('注销失败', err instanceof Error ? err.message : undefined)
  } finally {
    deletingAccount.value = false
  }
}

/* ---------------- 作者档案编辑 ---------------- */

const authorOpen = ref(false)
const authorSaving = ref(false)
const authorForm = reactive({
  penName: '',
  workDirection: '',
  email: '',
  telPhone: '',
  chatAccount: '',
})
const authorErrors = ref<FieldError[]>([])
const authorSummary = ref<HTMLElement | null>(null)
const clipboardFailed = ref(false)

function onAuthorBlur(field: string) {
  const errs = validateAuthorForm(authorForm)
  authorErrors.value = [
    ...authorErrors.value.filter((e) => e.field !== field),
    ...errs.filter((e) => e.field === field),
  ]
}

/** creatingAuthor = 未开档走首次创建文案 */
const creatingAuthor = computed(() => !author.value)

function openAuthorEdit() {
  authorForm.penName = author.value?.penName ?? profile.value?.username ?? ''
  authorForm.workDirection = author.value?.workDirection?.trim() ?? ''
  authorForm.email = author.value?.email ?? ''
  authorForm.telPhone = author.value?.telPhone ?? ''
  authorForm.chatAccount = author.value?.chatAccount ?? ''
  authorErrors.value = []
  authorOpen.value = true
}

async function saveAuthor() {
  authorErrors.value = validateAuthorForm(authorForm)
  if (authorErrors.value.length) {
    await focusSummary(() => authorSummary.value)
    return
  }
  const penName = authorForm.penName.trim()
  const wasCreating = creatingAuthor.value
  authorSaving.value = true
  try {
    // 后端 upsert：无档案自动开档；空串字段会清空为 null
    author.value = await updateMyAuthorProfile({
      penName,
      workDirection: authorForm.workDirection.trim() || null,
      email: authorForm.email.trim() || null,
      telPhone: authorForm.telPhone.trim() || null,
      chatAccount: authorForm.chatAccount.trim() || null,
    })
    authorOpen.value = false
    toast.success(wasCreating ? '作者档案已开设' : '作者档案已保存')
  } catch (err) {
    toast.error('作者档案保存失败', err instanceof Error ? err.message : undefined)
  } finally {
    authorSaving.value = false
  }
}

/* ---------------- 邀请码复制 ---------------- */

async function copyInvite(code?: string | null) {
  if (!code) return
  try {
    await navigator.clipboard.writeText(code)
    clipboardFailed.value = false
    toast.success('邀请码已复制', code)
  } catch {
    clipboardFailed.value = true
    toast.warning('复制失败', '请在下方手动选中并复制邀请码')
  }
}
</script>

<template>
  <AppShell>
    <div class="flex items-center justify-between gap-3">
      <div>
        <h1 class="font-book text-xl font-semibold text-ink">个人主页</h1>
        <p class="mt-1 text-xs text-ink-secondary">执笔者档案：帐内资料与创作身份。</p>
      </div>
      <Button variant="ghost" size="sm" :loading="loading" @click="loadAll">
        <RefreshCw class="size-3.5" />
        刷新
      </Button>
    </div>

    <!-- 骨架 -->
    <div v-if="loading" class="mt-6 space-y-4">
      <Skeleton class="h-40 w-full rounded-lg" />
      <Skeleton class="h-24 w-full rounded-lg" />
      <Skeleton class="h-56 w-full rounded-lg" />
    </div>

    <template v-else>
      <!-- 用户卡 -->
      <Card class="mt-6">
        <div class="flex flex-col gap-5 sm:flex-row sm:items-center">
          <div class="relative shrink-0">
            <img
              v-if="profile?.userPhoto"
              :src="profile.userPhoto"
              :alt="displayName"
              class="size-16 shrink-0 rounded-full border border-mist-line object-cover"
            />
            <span
              v-else
              class="flex size-16 shrink-0 items-center justify-center rounded-full bg-ink-indigo/10 font-book text-2xl font-semibold text-ink-indigo"
              aria-hidden="true"
            >
              {{ avatarChar }}
            </span>
            <button
              type="button"
              data-upload-avatar
              aria-label="上传头像"
              :disabled="avatarUploading"
              class="absolute -bottom-1 -right-1 flex size-6 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary shadow-card transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:opacity-50"
              @click="pickAvatar"
            >
              <Camera class="size-3.5" />
            </button>
            <input
              ref="avatarInputRef"
              type="file"
              accept=".jpg,.jpeg,.png,.webp,image/jpeg,image/png,image/webp"
              data-avatar-input
              class="hidden"
              @change="onAvatarChange"
            />
          </div>
          <div class="min-w-0 flex-1">
            <div class="flex flex-wrap items-center gap-2">
              <h2 class="font-book text-xl font-semibold text-ink">{{ displayName }}</h2>
              <Badge :variant="profile?.userSex === 0 || profile?.userSex === 1 ? 'cinnabar' : 'mist'">
                {{ sexText }}
              </Badge>
            </div>
            <p class="mt-1 truncate text-xs text-ink-secondary">
              @{{ profile?.username || '—' }}
              <span class="text-mist"> · 用户 ID {{ profile?.id ?? store.userId ?? '—' }}</span>
            </p>
            <p class="mt-1 text-[11px] text-mist">执笔始于 {{ formatDate(profile?.createTime) }}</p>
          </div>
          <Button variant="outline" size="sm" class="shrink-0 self-start sm:self-auto" @click="openProfileEdit">
            <Pencil class="size-3.5" />
            编辑资料
          </Button>
        </div>
      </Card>

      <!-- 数据统计 -->
      <div class="mt-4 grid grid-cols-3 gap-4">
        <RouterLink to="/workbench" class="focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 focus-visible:rounded-lg">
          <Card class="transition-shadow duration-200 ease-[var(--ease-paper)] hover:shadow-card-hover">
            <div class="flex items-center gap-3">
              <span class="flex size-9 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
                <Feather class="size-4" />
              </span>
              <div class="min-w-0">
                <p class="font-book text-lg font-semibold leading-tight text-ink">{{ worksCount }}</p>
                <p class="mt-0.5 text-[11px] text-mist">我的作品</p>
              </div>
            </div>
          </Card>
        </RouterLink>
        <RouterLink to="/bookshelf" class="focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 focus-visible:rounded-lg">
          <Card class="transition-shadow duration-200 ease-[var(--ease-paper)] hover:shadow-card-hover">
            <div class="flex items-center gap-3">
              <span class="flex size-9 shrink-0 items-center justify-center rounded-md bg-cinnabar-wash text-cinnabar">
                <Library class="size-4" />
              </span>
              <div class="min-w-0">
                <p class="font-book text-lg font-semibold leading-tight text-ink">{{ readingCount }}</p>
                <p class="mt-0.5 text-[11px] text-mist">在读之书</p>
              </div>
            </div>
          </Card>
        </RouterLink>
        <Card>
          <div class="flex items-center gap-3">
            <span class="flex size-9 shrink-0 items-center justify-center rounded-md bg-paper text-ink-secondary">
              <Coins class="size-4" />
            </span>
            <div class="min-w-0">
              <p class="font-book text-lg font-semibold leading-tight text-ink">
                {{ (profile?.accountBalance ?? 0).toLocaleString() }}
              </p>
              <p class="mt-0.5 text-[11px] text-mist">账户余额</p>
              <p class="mt-0.5 text-[10px] leading-tight text-mist">
                充值未开放 ·
                <RouterLink
                  v-if="firstBookId"
                  :to="`/governance/${firstBookId}`"
                  class="underline decoration-mist underline-offset-2 transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                >查看成本账本</RouterLink>
                <span v-else>创作后可见 AI 消耗</span>
              </p>
            </div>
          </div>
        </Card>
      </div>

      <!-- 账号安全（A6）：仅登录态修改密码；忘记密码待邮箱找回方案确认后另行接入 -->
      <Card class="mt-4">
        <template #title>账号安全</template>
        <template #action>
          <span class="flex items-center gap-2">
            <Button variant="outline" size="sm" @click="openPasswordChange">
              <KeyRound class="size-3.5" />
              修改密码
            </Button>
            <Button variant="ghost" size="sm" class="text-cinnabar" data-delete-account-open @click="openDeleteAccount">
              注销账号
            </Button>
          </span>
        </template>
        <p class="text-sm leading-6 text-ink-secondary">
          修改密码后，服务端会撤销该账号的全部登录令牌，所有设备都需要用新密码重新登录。
        </p>
      </Card>

      <!-- 作者档案 -->
      <Card class="mt-4">
        <template #title>作者档案</template>
        <template #description>笔名将用于作品署名与展示页作者栏。</template>
        <template #action>
          <Button variant="outline" size="sm" @click="openAuthorEdit">
            <PenLine class="size-3.5" />
            {{ author ? '编辑档案' : '开设档案' }}
          </Button>
        </template>

        <div v-if="author">
          <!-- 笔名行 -->
          <div class="flex flex-wrap items-center gap-3 border-b border-mist-line pb-4">
            <span class="font-book text-2xl font-semibold text-ink">{{ author.penName || '未署笔名' }}</span>
            <Badge :variant="author.workDirection?.trim() ? 'default' : 'mist'">
              {{ directionText }}
            </Badge>
            <span class="text-[11px] text-mist">开档于 {{ formatDate(author.createTime) }}</span>
          </div>

          <!-- 联络方式 -->
          <div class="mt-4 grid gap-px overflow-hidden rounded-md border border-mist-line bg-mist-line sm:grid-cols-2">
            <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
              <Mail class="mt-0.5 size-4 shrink-0 text-mist" />
              <div class="min-w-0">
                <p class="text-[11px] text-mist">电子邮箱</p>
                <p class="mt-0.5 break-all text-sm text-ink">{{ author.email || '—' }}</p>
              </div>
            </div>
            <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
              <Phone class="mt-0.5 size-4 shrink-0 text-mist" />
              <div class="min-w-0">
                <p class="text-[11px] text-mist">联系电话</p>
                <p class="mt-0.5 break-all text-sm text-ink">{{ author.telPhone || '—' }}</p>
              </div>
            </div>
            <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
              <MessageCircle class="mt-0.5 size-4 shrink-0 text-mist" />
              <div class="min-w-0">
                <p class="text-[11px] text-mist">社交账号</p>
                <p class="mt-0.5 break-all text-sm text-ink">{{ author.chatAccount || '—' }}</p>
              </div>
            </div>
            <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
              <Ticket class="mt-0.5 size-4 shrink-0 text-mist" />
              <div class="min-w-0 flex-1">
                <p class="text-[11px] text-mist">邀请码</p>
                <div class="mt-1 flex items-center gap-2">
                  <span class="break-all font-book text-sm tracking-wider text-ink">{{ author.inviteCode || '—' }}</span>
                  <button
                    v-if="author.inviteCode"
                    type="button"
                    class="rounded-sm p-1 text-mist transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                    aria-label="复制邀请码"
                    @click="copyInvite(author.inviteCode)"
                  >
                    <Copy class="size-3.5" />
                  </button>
                </div>
                <p v-if="clipboardFailed && author.inviteCode" class="mt-1 text-[11px] text-cinnabar">
                  请手动选中复制：<span class="select-all font-book tracking-wider">{{ author.inviteCode }}</span>
                </p>
                <p class="mt-1 text-[11px] leading-4 text-mist">
                  分享给朋友即可；注册时填写邀请码的功能即将开放。
                </p>
              </div>
            </div>
          </div>
        </div>

        <!-- 空态：未开档 -->
        <div v-else class="flex flex-col items-center gap-4 py-12 text-center">
          <span class="flex size-12 items-center justify-center rounded-md bg-cinnabar-wash text-cinnabar">
            <Feather class="size-6" />
          </span>
          <div>
            <p class="font-book text-base font-semibold text-ink">尚未开设作者档案</p>
            <p class="mt-1 text-xs leading-relaxed text-ink-secondary">
              定下笔名与联络方式，作品署名将随之生效；创建作品时也会自动开档。
            </p>
          </div>
          <Button variant="cinnabar" @click="openAuthorEdit">
            <PenLine class="size-4" />
            开设作者档案
          </Button>
        </div>
      </Card>

      <!-- 我的大模型（按档位自配） -->
      <MyModelConfigCard />
    </template>

    <!-- 编辑资料对话框 -->
    <Dialog
      v-model:open="profileOpen"
      title="编辑资料"
      description="昵称与性别（昵称 1-20 字）。"
      width="sm"
    >
      <form class="space-y-4" @submit.prevent="saveProfile">
        <div
          v-if="profileErrors.length"
          ref="profileSummary"
          role="alert"
          tabindex="-1"
          class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-cinnabar focus-visible:outline-none"
        >
          <p class="font-medium">请修正以下问题：</p>
          <ul class="mt-1 list-disc pl-4">
            <li v-for="e in profileErrors" :key="e.field">{{ e.message }}</li>
          </ul>
        </div>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">昵称</span>
          <Input
            v-model="profileForm.nickName"
            placeholder="例：执墨君"
            maxlength="20"
            :aria-invalid="!!profileNicknameError"
            :aria-describedby="profileNicknameError ? 'profile-nickname-error' : undefined"
            @blur="onProfileBlur('nickName')"
          />
          <p v-if="profileNicknameError" id="profile-nickname-error" class="mt-1 text-xs text-cinnabar">
            {{ profileNicknameError }}
          </p>
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">性别</span>
          <Select
            v-model="profileForm.userSex"
            :options="[
              { label: '男', value: '0' },
              { label: '女', value: '1' },
            ]"
            placeholder="未设置"
            width-class="w-36"
          />
        </label>
      </form>
      <template #footer>
        <Button variant="ghost" @click="profileOpen = false">取消</Button>
        <Button variant="cinnabar" :loading="profileSaving" @click="saveProfile">保存</Button>
      </template>
    </Dialog>

    <!-- 修改密码对话框（A6） -->
    <Dialog
      v-model:open="passwordOpen"
      title="修改密码"
      description="验证旧密码后设置新密码（6-64 位）；成功后所有设备均需重新登录。"
      width="sm"
    >
      <form class="space-y-4" @submit.prevent="savePassword">
        <div
          v-if="passwordErrors.length"
          ref="passwordSummary"
          role="alert"
          tabindex="-1"
          class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-cinnabar focus-visible:outline-none"
        >
          <p class="font-medium">请修正以下问题：</p>
          <ul class="mt-1 list-disc pl-4">
            <li v-for="e in passwordErrors" :key="e.field">{{ e.message }}</li>
          </ul>
        </div>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">旧密码 <span class="text-cinnabar">*</span></span>
          <Input
            v-model="passwordForm.oldPassword"
            type="password"
            autocomplete="current-password"
            :aria-invalid="!!passwordOldError"
            :aria-describedby="passwordOldError ? 'password-old-error' : undefined"
          />
          <p v-if="passwordOldError" id="password-old-error" class="mt-1 text-xs text-cinnabar">
            {{ passwordOldError }}
          </p>
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">新密码 <span class="text-cinnabar">*</span></span>
          <Input
            v-model="passwordForm.newPassword"
            type="password"
            autocomplete="new-password"
            maxlength="64"
            :aria-invalid="!!passwordNewError"
            :aria-describedby="passwordNewError ? 'password-new-error' : undefined"
          />
          <p v-if="passwordNewError" id="password-new-error" class="mt-1 text-xs text-cinnabar">
            {{ passwordNewError }}
          </p>
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">确认新密码 <span class="text-cinnabar">*</span></span>
          <Input
            v-model="passwordForm.checkPassword"
            type="password"
            autocomplete="new-password"
            maxlength="64"
            :aria-invalid="!!passwordCheckError"
            :aria-describedby="passwordCheckError ? 'password-check-error' : undefined"
          />
          <p v-if="passwordCheckError" id="password-check-error" class="mt-1 text-xs text-cinnabar">
            {{ passwordCheckError }}
          </p>
        </label>
      </form>
      <template #footer>
        <Button variant="ghost" :disabled="passwordSaving" @click="passwordOpen = false">取消</Button>
        <Button variant="cinnabar" :loading="passwordSaving" @click="savePassword">确认修改</Button>
      </template>
    </Dialog>

    <!-- 注销账号对话框（C5）：当前密码确认 + 匿名化后果明示，确认后强制登出 -->
    <Dialog
      v-model:open="deleteOpen"
      title="注销账号"
      description="此操作不可撤销。"
      width="sm"
    >
      <div class="space-y-4">
        <p class="rounded-md border border-cinnabar/30 bg-cinnabar/8 px-3 py-2 text-xs leading-5 text-ink">
          注销后：账号名、昵称、笔名将被匿名化，头像与联系方式清除，账户余额清零，全部登录态撤销；
          已发布的作品将保留并以匿名作者名义公开展示。如需彻底删除作品内容，请先在创作台处理后再注销。
        </p>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">当前密码 <span class="text-cinnabar">*</span></span>
          <Input
            v-model="deletePassword"
            type="password"
            autocomplete="current-password"
            data-delete-password
            aria-label="当前密码"
          />
        </label>
      </div>
      <template #footer>
        <Button variant="ghost" :disabled="deletingAccount" @click="deleteOpen = false">取消</Button>
        <Button variant="cinnabar" :loading="deletingAccount" data-confirm-delete-account @click="confirmDeleteAccount">
          确认注销
        </Button>
      </template>
    </Dialog>

    <!-- 作者档案对话框 -->
    <Dialog
      v-model:open="authorOpen"
      title="作者档案"
      description="笔名必填（1-20 字）；其余留空表示不设置。"
      width="md"
    >
      <form class="space-y-4" @submit.prevent="saveAuthor">
        <div
          v-if="authorErrors.length"
          ref="authorSummary"
          role="alert"
          tabindex="-1"
          class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-cinnabar focus-visible:outline-none"
        >
          <p class="font-medium">请修正以下问题：</p>
          <ul class="mt-1 list-disc pl-4">
            <li v-for="e in authorErrors" :key="e.field">{{ e.message }}</li>
          </ul>
        </div>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">笔名 <span class="text-cinnabar">*</span></span>
          <Input
            v-model="authorForm.penName"
            placeholder="例：执墨君"
            maxlength="20"
            :aria-invalid="!!authorPenNameError"
            :aria-describedby="authorPenNameError ? 'author-penname-error' : undefined"
            @blur="onAuthorBlur('penName')"
          />
          <p v-if="authorPenNameError" id="author-penname-error" class="mt-1 text-xs text-cinnabar">
            {{ authorPenNameError }}
          </p>
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">创作方向</span>
          <Combobox
            v-model="authorForm.workDirection"
            :options="[
              { label: '男频', value: '男频' },
              { label: '女频', value: '女频' },
              { label: '无特定方向', value: '无特定方向' },
            ]"
            placeholder="选择或输入自定义方向（可留空）"
            maxlength="20"
          />
        </label>
        <div class="grid gap-4 sm:grid-cols-2">
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">电子邮箱</span>
            <Input
              v-model="authorForm.email"
              placeholder="name@example.com"
              maxlength="64"
              :aria-invalid="!!authorEmailError"
              :aria-describedby="authorEmailError ? 'author-email-error' : undefined"
              @blur="onAuthorBlur('email')"
            />
            <p v-if="authorEmailError" id="author-email-error" class="mt-1 text-xs text-cinnabar">
              {{ authorEmailError }}
            </p>
          </label>
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">联系电话</span>
            <Input
              v-model="authorForm.telPhone"
              placeholder="可选"
              maxlength="20"
              :aria-invalid="!!authorPhoneError"
              :aria-describedby="authorPhoneError ? 'author-phone-error' : undefined"
              @blur="onAuthorBlur('telPhone')"
            />
            <p v-if="authorPhoneError" id="author-phone-error" class="mt-1 text-xs text-cinnabar">
              {{ authorPhoneError }}
            </p>
          </label>
        </div>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">社交账号</span>
          <Input v-model="authorForm.chatAccount" placeholder="可选（微信 / QQ 等）" maxlength="64" />
        </label>
      </form>
      <template #footer>
        <Button variant="ghost" @click="authorOpen = false">取消</Button>
        <Button variant="cinnabar" :loading="authorSaving" @click="saveAuthor">
          {{ creatingAuthor ? '开档' : '保存' }}
        </Button>
      </template>
    </Dialog>
  </AppShell>
</template>
