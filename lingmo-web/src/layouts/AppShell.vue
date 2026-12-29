<script setup lang="ts">
/**
 * 门户壳（AppShell）：常驻于 PortalLayout。
 * 导航收为四项：创作 / 书架 / 发现 / 知识库；排行并入发现页分段切换。
 * 去掉顶栏「开始创作」（与导航「创作」同目标）；<lg 搜索收成图标并展开搜索行。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Bell,
  BookOpen,
  Check,
  CircleUserRound,
  Compass,
  Eye,
  Feather,
  Library,
  LogOut,
  Moon,
  Search,
  Sun,
} from 'lucide-vue-next'
import { DropdownMenu, DropdownItem } from '@/components/ui'
import { APP_THEMES, useAppTheme, type AppTheme } from '@/composables/useAppTheme'
import { useAuth } from '@/composables/useAuth'
import { getMyProfile } from '@/api/user'
import {
  getUnreadNotificationCount,
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '@/api/notifications'
import type { NotificationVo } from '@/api/types'
import { cn } from '@/utils/cn'

const route = useRoute()
const router = useRouter()
const { store, logout } = useAuth()
const { theme, setTheme } = useAppTheme()
const themeMenuOpen = ref(false)
const userMenuOpen = ref(false)
const profileName = ref('')

const themeIcons: Record<AppTheme, Component> = {
  paper: Sun,
  sepia: Eye,
  night: Moon,
}
const activeThemeMeta = computed(() => APP_THEMES.find((item) => item.value === theme.value) ?? APP_THEMES[0]!)

onMounted(async () => {
  if (!store.isLoggedIn) return
  try {
    const profile = await getMyProfile()
    profileName.value = profile.nickName || profile.username || ''
  } catch {
    // 资料加载失败时头像回落为用户 ID 尾号，不打扰主流程
  }
  void loadUnreadCount()
  notificationTimer = setInterval(() => void loadUnreadCount(), 60_000)
})

onBeforeUnmount(() => {
  if (notificationTimer != null) clearInterval(notificationTimer)
})

/* ---------------- 站内通知（T7）：铃铛徽标 + 面板，60s 轮询未读数 ---------------- */

const unreadCount = ref(0)
const bellOpen = ref(false)
const notifications = ref<NotificationVo[]>([])
let notificationTimer: ReturnType<typeof setInterval> | null = null

async function loadUnreadCount() {
  if (!store.isLoggedIn) return
  try {
    const result = await getUnreadNotificationCount()
    unreadCount.value = result.count ?? 0
  } catch {
    // 通知计数失败静默（徽标保持上次值，不打扰主流程）
  }
}

async function loadNotifications() {
  try {
    notifications.value = await listNotifications(30)
  } catch {
    notifications.value = []
  }
}

watch(bellOpen, (open) => {
  if (open) void loadNotifications()
})

async function openNotification(item: NotificationVo) {
  if (!item.isRead) {
    item.isRead = 1
    unreadCount.value = Math.max(0, unreadCount.value - 1)
    try {
      await markNotificationRead(item.id)
    } catch {
      // 已读标记失败不阻断跳转，下次打开面板会重新拉列表校正
    }
  }
  bellOpen.value = false
  if (item.link) void router.push(item.link)
}

async function markAllRead() {
  try {
    await markAllNotificationsRead()
  } catch {
    // 失败时仍按本地列表校正一次
  }
  unreadCount.value = 0
  notifications.value = notifications.value.map((n) => ({ ...n, isRead: 1 }))
}

function formatNotificationTime(v?: string | null): string {
  return v ? String(v).replace('T', ' ').slice(0, 16) : ''
}

const avatarLetter = computed(() =>
  profileName.value ? profileName.value.slice(0, 1) : store.userId ? String(store.userId).slice(-2) : '客',
)

/** 门户主导航：四项；排行归入发现（/ranking 仍可直达，命令面板也保留排行） */
const navItems = [
  { label: '创作', to: '/workbench', icon: Feather, match: /^\/workbench/ },
  { label: '书架', to: '/bookshelf', icon: Library, match: /^\/bookshelf/ },
  { label: '发现', to: '/discover', icon: Compass, match: /^\/(discover|ranking)/ },
  { label: '知识库', to: '/knowledgeBaseList', icon: BookOpen, match: /^\/knowledgeBase/ },
]

/** 移动端底部导航：五项（含「我的」） */
const mobileNavItems = [
  ...navItems,
  { label: '我的', to: '/profile', icon: CircleUserRound, match: /^\/profile/ },
]

const activeItem = computed(() => navItems.find((item) => item.match.test(route.path)))
const activeMobileItem = computed(() => mobileNavItems.find((item) => item.match.test(route.path)))

/* ---------------- 顶栏搜索（C1）：回车跳发现页并带关键词 ---------------- */

const shellKeyword = ref('')
const mobileSearchOpen = ref(false)
/** 发现/排行页自带搜索与筛选，顶栏不重复显示搜索框 */
const showShellSearch = computed(() => route.path !== '/discover' && route.path !== '/ranking')

watch(
  () => route.query.keyword,
  (value) => {
    shellKeyword.value = typeof value === 'string' ? value : ''
  },
  { immediate: true },
)

/** ⌘K 徽标可点击：派发全局快捷键事件唤起命令面板（与键盘通道同一入口） */
function openCommandPalette() {
  window.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', ctrlKey: true, bubbles: true }))
}

function submitShellSearch() {
  const keyword = shellKeyword.value.trim()
  mobileSearchOpen.value = false
  void router.push(keyword ? `/discover?keyword=${encodeURIComponent(keyword)}` : '/discover')
}
</script>

<template>
  <div class="flex min-h-screen flex-col bg-paper">
    <header class="sticky top-0 z-[var(--z-sticky)] border-b border-mist-line bg-paper-surface/95 backdrop-blur-sm">
      <div class="mx-auto flex h-14 w-full max-w-6xl items-center gap-3 px-4 sm:gap-4 sm:px-6">
        <!-- 品牌：灵墨 -->
        <RouterLink
          to="/workbench"
          class="flex shrink-0 items-center gap-2 rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="灵墨 首页"
        >
          <span class="flex size-7 items-center justify-center rounded-sm bg-ink-indigo font-book text-sm font-bold text-paper-surface" aria-hidden="true">墨</span>
          <span class="font-book text-base font-semibold tracking-wide text-ink">灵墨</span>
          <span class="hidden text-caption leading-none text-ink-tertiary xl:block">AI 小说创作平台</span>
        </RouterLink>

        <nav class="ml-1 hidden items-center gap-0.5 sm:flex" aria-label="主导航">
          <RouterLink
            v-for="item in navItems"
            :key="item.to"
            :to="item.to"
            :aria-current="activeItem?.to === item.to ? 'page' : undefined"
            :class="cn(
              'relative inline-flex h-9 items-center gap-1.5 rounded-md px-2.5 text-body-sm font-medium transition-colors duration-150 ease-[var(--ease-paper)]',
              'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 lg:px-3',
              activeItem?.to === item.to
                ? 'bg-ink-indigo/8 text-ink-indigo'
                : 'text-ink-secondary hover:bg-paper hover:text-ink',
            )"
          >
            <component :is="item.icon" class="size-3.5" aria-hidden="true" />
            {{ item.label }}
            <span
              v-if="activeItem?.to === item.to"
              data-nav-indicator
              class="motion-nav-line absolute inset-x-2.5 bottom-0.5 h-0.5 rounded-full bg-ink-indigo"
              aria-hidden="true"
            />
          </RouterLink>
        </nav>

        <div class="ml-auto flex items-center gap-1.5 sm:gap-2">
          <!-- ≥lg：顶栏搜索框 -->
          <form
            v-if="showShellSearch"
            class="hidden w-48 lg:block xl:w-56"
            @submit.prevent="submitShellSearch"
          >
            <div class="relative">
              <Search class="pointer-events-none absolute left-2.5 top-1/2 size-3.5 -translate-y-1/2 text-ink-tertiary" aria-hidden="true" />
              <input
                v-model="shellKeyword"
                type="search"
                placeholder="搜书名或作者"
                maxlength="50"
                data-shell-search
                aria-label="搜索书名或作者"
                class="h-9 w-full rounded-md border border-mist-line bg-paper-surface pl-8 pr-10 text-body-sm text-ink placeholder:text-ink-tertiary focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
              />
              <button
                type="button"
                class="absolute right-2 top-1/2 -translate-y-1/2 rounded border border-mist-line bg-paper px-1 py-px text-caption leading-tight text-ink-tertiary transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                aria-label="打开命令面板"
                title="命令面板快捷键"
                @click="openCommandPalette"
              >⌘K</button>
            </div>
          </form>
          <!-- <lg：搜索收成图标，点击展开搜索行 -->
          <button
            v-if="showShellSearch"
            type="button"
            class="inline-flex size-9 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 lg:hidden"
            aria-label="搜索"
            :aria-expanded="mobileSearchOpen"
            @click="mobileSearchOpen = !mobileSearchOpen"
          >
            <Search class="size-4" />
          </button>

          <DropdownMenu v-model:open="themeMenuOpen">
            <template #trigger>
              <button
                type="button"
                data-theme-trigger
                class="inline-flex size-9 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                aria-label="切换主题"
                :title="`切换主题 · 当前：${activeThemeMeta.label}`"
              >
                <component :is="themeIcons[theme]" class="size-4" aria-hidden="true" />
              </button>
            </template>
            <DropdownItem
              v-for="item in APP_THEMES"
              :key="item.value"
              :data-theme-option="item.value"
              :aria-checked="theme === item.value"
              @select="setTheme(item.value)"
            >
              <component :is="themeIcons[item.value]" class="size-3.5 shrink-0 text-ink-secondary" aria-hidden="true" />
              <span class="flex-1">
                <span class="font-medium">{{ item.label }}</span>
                <span class="ml-1.5 text-caption text-ink-tertiary">{{ item.desc }}</span>
              </span>
              <Check v-if="theme === item.value" class="size-3.5 shrink-0 text-ink-indigo" aria-hidden="true" />
            </DropdownItem>
          </DropdownMenu>

          <DropdownMenu v-if="store.isLoggedIn" v-model:open="bellOpen">
            <template #trigger>
              <button
                type="button"
                class="relative inline-flex size-9 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                aria-label="通知"
              >
                <Bell class="size-4" />
                <span
                  v-if="unreadCount > 0"
                  data-notification-badge
                  class="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-cinnabar px-1 text-caption font-semibold leading-none text-paper-surface"
                >{{ unreadCount > 99 ? '99+' : unreadCount }}</span>
              </button>
            </template>
            <div class="w-80 max-w-[calc(100vw-2rem)]">
              <div class="flex items-center justify-between px-3 py-2">
                <span class="text-xs font-medium text-ink">通知</span>
                <button
                  type="button"
                  class="rounded-sm text-xs text-ink-secondary transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                  data-mark-all-read
                  @click="markAllRead"
                >
                  全部已读
                </button>
              </div>
              <p v-if="notifications.length === 0" class="px-3 pb-3 text-xs text-ink-tertiary">暂无通知</p>
              <ul v-else class="max-h-80 overflow-y-auto pb-1">
                <li v-for="item in notifications" :key="item.id">
                  <button
                    type="button"
                    class="flex w-full items-start gap-2 px-3 py-2 text-left transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
                    :data-notification-id="item.id"
                    @click="openNotification(item)"
                  >
                    <span
                      v-if="!item.isRead"
                      class="mt-1.5 size-1.5 shrink-0 rounded-full bg-cinnabar"
                      aria-hidden="true"
                    />
                    <span class="min-w-0 flex-1">
                      <span class="block truncate text-xs font-medium text-ink">{{ item.title }}</span>
                      <span v-if="item.content" class="mt-0.5 block truncate text-xs text-ink-secondary">{{ item.content }}</span>
                      <span class="mt-0.5 block text-caption text-ink-tertiary">{{ formatNotificationTime(item.createTime) }}</span>
                    </span>
                  </button>
                </li>
              </ul>
            </div>
          </DropdownMenu>

          <DropdownMenu v-model:open="userMenuOpen">
            <template #trigger>
              <button
                type="button"
                class="flex size-8 items-center justify-center rounded-full border border-mist-line bg-paper-surface font-book text-xs text-ink transition-colors hover:border-ink-indigo/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                aria-label="用户菜单"
              >
                {{ avatarLetter }}
              </button>
            </template>
            <div class="px-2.5 py-1.5 text-xs text-ink-secondary">
              {{ profileName || (store.userId ? `用户 ${store.userId}` : '—') }}
            </div>
            <template v-if="store.isLoggedIn">
              <DropdownItem @select="router.push('/profile')">
                <CircleUserRound class="size-3.5" />
                个人主页
              </DropdownItem>
              <DropdownItem @select="router.push('/workbench')">
                <BookOpen class="size-3.5" />
                我的作品
              </DropdownItem>
              <DropdownItem danger @select="logout()">
                <LogOut class="size-3.5" />
                登出
              </DropdownItem>
            </template>
            <template v-else>
              <DropdownItem @select="router.push('/login')">
                <CircleUserRound class="size-3.5" />
                登录
              </DropdownItem>
              <DropdownItem @select="router.push('/register')">
                <Feather class="size-3.5" />
                注册
              </DropdownItem>
            </template>
          </DropdownMenu>
        </div>
      </div>

      <!-- 窄屏搜索展开行（<lg） -->
      <div v-if="mobileSearchOpen && showShellSearch" class="border-t border-mist-line px-4 pb-3 pt-2 lg:hidden">
        <form data-mobile-search-form @submit.prevent="submitShellSearch">
          <div class="relative">
            <Search class="pointer-events-none absolute left-2.5 top-1/2 size-3.5 -translate-y-1/2 text-ink-tertiary" aria-hidden="true" />
            <input
              v-model="shellKeyword"
              data-mobile-search
              type="search"
              placeholder="搜书名或作者"
              maxlength="50"
              aria-label="搜索书名或作者"
              class="h-9 w-full rounded-md border border-mist-line bg-paper-surface pl-8 pr-3 text-body-sm text-ink placeholder:text-ink-tertiary focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
            />
          </div>
        </form>
      </div>
    </header>

    <main class="mx-auto w-full max-w-6xl flex-1 px-4 pt-6 pb-24 sm:px-6 sm:pb-8">
      <slot />
    </main>

    <!-- 移动端底部主导航：五项 -->
    <nav
      aria-label="移动端主导航"
      class="fixed inset-x-0 bottom-0 z-[var(--z-bottom-nav)] border-t border-mist-line bg-paper-surface/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-sm sm:hidden"
    >
      <div class="flex">
        <RouterLink
          v-for="item in mobileNavItems"
          :key="item.to"
          :to="item.to"
          :aria-current="activeMobileItem?.to === item.to ? 'page' : undefined"
          class="relative flex flex-1 flex-col items-center gap-0.5 py-2 text-caption font-medium transition-colors duration-150 ease-[var(--ease-paper)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
          :class="activeMobileItem?.to === item.to ? 'text-ink-indigo' : 'text-ink-secondary'"
        >
          <span
            v-if="activeMobileItem?.to === item.to"
            class="motion-nav-line absolute inset-x-5 top-0 h-0.5 rounded-full bg-ink-indigo"
            aria-hidden="true"
          />
          <component :is="item.icon" class="size-4" aria-hidden="true" />
          {{ item.label }}
        </RouterLink>
      </div>
    </nav>

    <footer class="border-t border-mist-line py-4 text-center text-caption text-ink-tertiary">
      灵墨 · 落笔成章，一卷成书
    </footer>
  </div>
</template>
