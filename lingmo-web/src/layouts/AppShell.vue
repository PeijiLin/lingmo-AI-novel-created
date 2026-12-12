<script setup lang="ts">
/**
 * 门户壳（AppShell）：主导航「创作第一」（规范 4.1）
 * 创作工作台为主入口；书架/发现/知识库为创作成果的展示与辅助入口。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Bell, BookOpen, CircleUserRound, Feather, Library, Search, LogOut, Trophy } from 'lucide-vue-next'
import { DropdownMenu, DropdownItem, Button } from '@/components/ui'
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
const userMenuOpen = ref(false)
const profileName = ref('')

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

const navItems = [
  { label: '创作工作台', to: '/workbench', icon: Feather, match: /^\/workbench/ },
  { label: '我的书架', to: '/bookshelf', icon: Library, match: /^\/bookshelf/ },
  { label: '发现', to: '/discover', icon: Search, match: /^\/discover/ },
  { label: '排行', to: '/ranking', icon: Trophy, match: /^\/ranking/ },
  { label: '知识库', to: '/knowledgeBaseList', icon: BookOpen, match: /^\/knowledgeBase/ },
]

const activeItem = computed(() => navItems.find((item) => item.match.test(route.path)))

/* ---------------- 顶栏搜索（C1）：回车跳发现页并带关键词 */

const shellKeyword = ref('')
const mobileSearchOpen = ref(false)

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
    <header class="sticky top-0 z-30 border-b border-mist-line bg-paper-surface/95 backdrop-blur-sm">
      <div class="mx-auto flex h-14 w-full max-w-6xl items-center gap-4 px-4 sm:px-6">
        <!-- 品牌：纸墨书卷 -->
        <RouterLink to="/workbench" class="flex items-center gap-2.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 focus-visible:rounded-sm">
          <span class="flex size-7 items-center justify-center rounded-sm bg-ink-indigo font-book text-sm font-bold text-paper-surface" aria-hidden="true">墨</span>
          <span class="font-book text-base font-semibold text-ink">纸墨书卷</span>
          <span class="hidden text-[10px] leading-none text-mist sm:block">AI 小说创作平台</span>
        </RouterLink>

        <nav class="ml-2 hidden items-center gap-1 sm:flex" aria-label="主导航">
          <RouterLink
            v-for="item in navItems"
            :key="item.to"
            :to="item.to"
            :class="cn(
              'inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[13px] font-medium transition-colors duration-150 ease-[var(--ease-paper)]',
              'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              activeItem?.to === item.to
                ? 'bg-ink-indigo/10 text-ink-indigo'
                : 'text-ink-secondary hover:bg-paper hover:text-ink',
            )"
          >
            <component :is="item.icon" class="size-3.5" />
            {{ item.label }}
          </RouterLink>
        </nav>

        <form v-if="route.path !== '/discover'" class="ml-4 hidden min-w-0 flex-1 sm:block sm:max-w-[220px]" @submit.prevent="submitShellSearch">
          <div class="relative">
            <Search class="pointer-events-none absolute left-2.5 top-1/2 size-3.5 -translate-y-1/2 text-mist" />
            <input
              v-model="shellKeyword"
              type="search"
              placeholder="搜书名或作者"
              maxlength="50"
              data-shell-search
              aria-label="搜索书名或作者"
              class="h-9 w-full rounded-md border border-mist-line bg-paper-surface pl-8 pr-10 text-sm text-ink placeholder:text-mist focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
            />
            <button
              type="button"
              class="absolute right-2 top-1/2 -translate-y-1/2 rounded border border-mist-line bg-paper px-1 py-px text-[9px] leading-tight text-mist transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              aria-label="打开命令面板"
              title="命令面板快捷键"
              @click="openCommandPalette"
            >⌘K</button>
          </div>
        </form>

        <div class="ml-auto flex items-center gap-2">
          <button
            v-if="route.path !== '/discover'"
            type="button"
            class="inline-flex size-9 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 sm:hidden"
            aria-label="搜索"
            :aria-expanded="mobileSearchOpen"
            @click="mobileSearchOpen = !mobileSearchOpen"
          >
            <Search class="size-4" />
          </button>
          <!-- T17：在工作台时与导航「创作工作台」同目标，不重复显示 -->
          <RouterLink v-if="route.path !== '/workbench'" to="/workbench">
            <Button variant="cinnabar" size="sm">
              <Feather class="size-3.5" />
              开始创作
            </Button>
          </RouterLink>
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
                  class="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-cinnabar px-1 text-[9px] font-semibold text-paper-surface"
                >{{ unreadCount > 99 ? '99+' : unreadCount }}</span>
              </button>
            </template>
            <div class="w-80 max-w-[calc(100vw-2rem)]">
              <div class="flex items-center justify-between px-3 py-2">
                <span class="text-xs font-medium text-ink">通知</span>
                <button
                  type="button"
                  class="rounded-sm text-[11px] text-ink-secondary transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                  data-mark-all-read
                  @click="markAllRead"
                >
                  全部已读
                </button>
              </div>
              <p v-if="notifications.length === 0" class="px-3 pb-3 text-xs text-mist">暂无通知</p>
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
                      <span v-if="item.content" class="mt-0.5 block truncate text-[11px] text-ink-secondary">{{ item.content }}</span>
                      <span class="mt-0.5 block text-[10px] text-mist">{{ formatNotificationTime(item.createTime) }}</span>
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
      <!-- 移动端搜索展开行：桌面顶栏搜索在小屏隐藏时由它替代 -->
      <div v-if="mobileSearchOpen" class="border-t border-mist-line px-4 pb-3 pt-2 sm:hidden">
        <form data-mobile-search-form @submit.prevent="submitShellSearch">
          <div class="relative">
            <Search class="pointer-events-none absolute left-2.5 top-1/2 size-3.5 -translate-y-1/2 text-mist" />
            <input
              v-model="shellKeyword"
              data-mobile-search
              type="search"
              placeholder="搜书名或作者"
              maxlength="50"
              aria-label="搜索书名或作者"
              class="h-9 w-full rounded-md border border-mist-line bg-paper-surface pl-8 pr-3 text-sm text-ink placeholder:text-mist focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
            />
          </div>
        </form>
      </div>
    </header>

    <main class="mx-auto w-full max-w-6xl flex-1 px-4 pt-6 pb-24 sm:px-6 sm:pb-6">
      <slot />
    </main>

    <!-- 移动端底部主导航：与桌面导航共用 navItems 单一数据源 -->
    <nav
      aria-label="移动端主导航"
      class="fixed inset-x-0 bottom-0 z-40 border-t border-mist-line bg-paper-surface/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-sm sm:hidden"
    >
      <div class="flex">
        <RouterLink
          v-for="item in navItems"
          :key="item.to"
          :to="item.to"
          class="flex flex-1 flex-col items-center gap-0.5 py-2 text-[10px] font-medium transition-colors duration-150 ease-[var(--ease-paper)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
          :class="activeItem?.to === item.to ? 'text-ink-indigo' : 'text-ink-secondary'"
        >
          <component :is="item.icon" class="size-4" />
          {{ item.label }}
        </RouterLink>
      </div>
    </nav>

    <footer class="border-t border-mist-line py-4 text-center text-[11px] text-mist">
      纸墨书卷 · 可信多智能体协同小说创作平台
    </footer>
  </div>
</template>
