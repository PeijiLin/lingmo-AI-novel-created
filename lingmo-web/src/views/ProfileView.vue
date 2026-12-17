<script setup lang="ts">
/**
 * 个人主页（规范 4.2：执笔者档案）
 * 三段式：用户卡（头像/昵称/性别/注册时间）→ 数据统计（作品/在读/余额）→ 作者档案（笔名/联系/邀请码）。
 * 作者档案未开档时给出「开设档案」引导；创建作品亦会自动开档（后端 resolveByUserId）。
 * 弹窗群（资料/改密/注销/作者档案）拆在 components/profile/ProfileDialogs.vue。
 */
import { computed, onMounted, ref } from 'vue'
import { RefreshCw } from 'lucide-vue-next'
import MyModelConfigCard from '@/components/base/MyModelConfigCard.vue'
import { Button, PageHeader, Skeleton } from '@/components/ui'
import InkError from '@/components/base/InkError.vue'
import ProfileIdentity from '@/components/profile/ProfileIdentity.vue'
import ProfileStats from '@/components/profile/ProfileStats.vue'
import ProfileSecurity from '@/components/profile/ProfileSecurity.vue'
import ProfileAuthor from '@/components/profile/ProfileAuthor.vue'
import ProfileDialogs from '@/components/profile/ProfileDialogs.vue'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { listAuthorBooks } from '@/api/books'
import { getMyAuthorProfile, getMyProfile, uploadAvatar } from '@/api/user'
import { listMyBookProgress } from '@/api/progress'
import type { AuthorProfileVo, ContinueReadingVo, UserProfileVo } from '@/api/types'
import { readProgressStorage } from '@/utils/readingProgress'
import { readFinishedStorage } from '@/utils/readingFinish'
import { countUnfinishedReading, mergeContinueReading } from '@/utils/bookshelf'

const toast = useToast()
const { store } = useAuth()

/* ---------------- 加载 ---------------- */

const profile = ref<UserProfileVo | null>(null)
const author = ref<AuthorProfileVo | null>(null)
const loading = ref(false)
const loadError = ref<string | null>(null)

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
    const local = readProgressStorage()
    const finished = readFinishedStorage()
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
  loadError.value = null
  try {
    // 用户资料与作者档案并行；作品数仅作统计（失败不阻塞主页）
    const [me, myAuthor] = await Promise.all([
      getMyProfile(),
      getMyAuthorProfile().catch(() => null),
    ])
    profile.value = me
    if (!me) {
      loadError.value = '请稍后重试'
      return
    }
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
    loadError.value = err instanceof Error ? err.message : '请稍后重试'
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

const joinedAt = computed(() => formatDate(profile.value?.createTime))
const authorCreatedAt = computed(() => formatDate(author.value?.createTime))
const sexSet = computed(() => profile.value?.userSex === 0 || profile.value?.userSex === 1)

const anchorItems = [
  { id: 'profile-identity', label: '资料' },
  { id: 'profile-stats', label: '统计' },
  { id: 'profile-security', label: '账号安全' },
  { id: 'profile-author', label: '作者档案' },
  { id: 'profile-models', label: '模型配置' },
]

/* ---------------- 头像上传（C5） ---------------- */

const avatarUploading = ref(false)

async function handleAvatarFile(file: File) {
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

/* ---------------- 邀请码复制 ---------------- */

const clipboardFailed = ref(false)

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

/* ---------------- 弹窗桥接 ---------------- */

const dialogs = ref<InstanceType<typeof ProfileDialogs> | null>(null)
const openProfileEdit = () => dialogs.value?.openProfileEdit()
const openPasswordChange = () => dialogs.value?.openPasswordChange()
const openDeleteAccount = () => dialogs.value?.openDeleteAccount()
const openAuthorEdit = () => dialogs.value?.openAuthorEdit()
</script>

<template>
  <div>
    <PageHeader title="个人主页" description="执笔者档案：帐内资料与创作身份。">
      <template #actions>
        <Button variant="ghost" size="icon-sm" aria-label="刷新" title="刷新" :loading="loading" @click="loadAll">
          <RefreshCw class="size-4" />
        </Button>
      </template>
    </PageHeader>

    <!-- 分组锚点：<lg 顶部横向滚动条 -->
    <nav
      class="mt-4 flex gap-1 overflow-x-auto rounded-lg border border-mist-line bg-paper-surface p-1 lg:hidden"
      aria-label="个人主页分区"
    >
      <a
        v-for="item in anchorItems"
        :key="item.id"
        :href="`#${item.id}`"
        class="shrink-0 rounded-md px-3 py-1.5 text-body-sm text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      >
        {{ item.label }}
      </a>
    </nav>

    <div class="mt-6 lg:grid lg:grid-cols-[10rem_minmax(0,1fr)] lg:gap-8">
      <!-- 分组锚点：≥lg 左侧粘性 -->
      <nav class="hidden lg:block" aria-label="个人主页分区">
        <ul class="sticky top-20 space-y-1">
          <li v-for="item in anchorItems" :key="item.id">
            <a
              :href="`#${item.id}`"
              class="block rounded-md px-3 py-2 text-body-sm text-ink-secondary transition-colors hover:bg-paper-surface hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            >
              {{ item.label }}
            </a>
          </li>
        </ul>
      </nav>

      <div class="min-w-0">
        <!-- 骨架 -->
        <div v-if="loading" class="space-y-4">
          <Skeleton class="h-40 w-full rounded-lg" />
          <Skeleton class="h-24 w-full rounded-lg" />
          <Skeleton class="h-56 w-full rounded-lg" />
        </div>

        <InkError
          v-else-if="loadError"
          title="个人资料加载失败"
          :description="loadError"
          @retry="loadAll"
        />

        <template v-else>
          <!-- 资料 -->
          <section id="profile-identity" class="scroll-mt-20">
            <ProfileIdentity
              :display-name="displayName"
              :avatar-char="avatarChar"
              :sex-text="sexText"
              :sex-set="sexSet"
              :user-photo="profile?.userPhoto"
              :username="profile?.username"
              :user-id="profile?.id ?? store.userId ?? '—'"
              :joined-at="joinedAt"
              :uploading="avatarUploading"
              @file="handleAvatarFile"
              @edit="openProfileEdit"
            />
          </section>

          <!-- 统计 -->
          <section id="profile-stats" class="mt-6 scroll-mt-20">
            <ProfileStats
              :works-count="worksCount"
              :reading-count="readingCount"
              :balance="profile?.accountBalance ?? 0"
              :first-book-id="firstBookId"
            />
          </section>

          <!-- 账号安全（A6）：仅登录态修改密码；忘记密码待邮箱找回方案确认后另行接入 -->
          <section id="profile-security" class="mt-6 scroll-mt-20">
            <ProfileSecurity
              @change-password="openPasswordChange"
              @delete-account="openDeleteAccount"
            />
          </section>

          <!-- 作者档案 -->
          <section id="profile-author" class="mt-6 scroll-mt-20">
            <ProfileAuthor
              :author="author"
              :direction-text="directionText"
              :created-at="authorCreatedAt"
              :clipboard-failed="clipboardFailed"
              @edit="openAuthorEdit"
              @copy="copyInvite"
            />
          </section>

          <!-- 我的大模型（按档位自配） -->
          <section id="profile-models" class="mt-6 scroll-mt-20">
            <MyModelConfigCard />
          </section>
        </template>
      </div>
    </div>

    <ProfileDialogs
      ref="dialogs"
      :profile="profile"
      :author="author"
      @update:profile="profile = $event"
      @update:author="author = $event"
    />
  </div>
</template>
