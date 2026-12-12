<!-- src/App.vue：根组件（所有页面自带纸墨壳 / 独立布局，此处仅挂载） -->
<template>
  <RouterView />
  <ToastHost />
  <CommandPalette :commands="paletteCommands" />
  <div
    v-if="cover !== 'idle'"
    data-route-cover
    :data-phase="cover"
    class="route-cover"
    aria-hidden="true"
  />
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ToastHost } from '@/components/ui'
import CommandPalette from '@/components/base/CommandPalette.vue'
import { useMotionPreference } from '@/composables/useMotionPreference'
import { shouldCover } from '@/utils/routeTransition'

// 首屏即写入 html[data-motion]，避免动效开关刷新后延迟一帧才生效
useMotionPreference()

const router = useRouter()
const paletteCommands = [
  { id: 'home', label: '书架', hint: '回到书架', run: () => router.push('/bookshelf') },
  { id: 'workbench', label: '创作台', hint: '进入创作工作台', run: () => router.push('/workbench') },
  { id: 'discover', label: '发现', hint: '发现与排行', run: () => router.push('/discover') },
  { id: 'ranking', label: '排行', hint: '按阅读量看热门作品', run: () => router.push('/ranking') },
  { id: 'knowledge', label: '知识库', hint: '角色卡与世界观素材', run: () => router.push('/knowledgeBaseList') },
  { id: 'profile', label: '个人主页', hint: '资料、作者档案与模型配置', run: () => router.push('/profile') },
]

/** 一级页面之间切换才铺一张纸；详情页来回不打断写作 */
const cover = ref<'idle' | 'in' | 'out'>('idle')
let firstTimer: ReturnType<typeof setTimeout> | null = null
let secondTimer: ReturnType<typeof setTimeout> | null = null

function clearTimers() {
  if (firstTimer) clearTimeout(firstTimer)
  if (secondTimer) clearTimeout(secondTimer)
  firstTimer = null
  secondTimer = null
}

router.beforeEach((to, from) => {
  if (!shouldCover(from.path, to.path)) return true
  clearTimers()
  cover.value = 'in'
  firstTimer = setTimeout(() => {
    cover.value = 'out'
    secondTimer = setTimeout(() => {
      cover.value = 'idle'
      clearTimers()
    }, 130)
  }, 120)
  return true
})

onBeforeUnmount(clearTimers)
</script>

<style scoped>
.route-cover {
  position: fixed;
  inset: 0;
  z-index: 80;
  pointer-events: none;
  background: var(--paper);
  transform: scaleY(0);
  transform-origin: top center;
  transition: transform 120ms var(--ease-paper);
}

.route-cover[data-phase='in'] {
  transform: scaleY(1);
}

.route-cover[data-phase='out'] {
  transform: scaleY(0);
  transform-origin: bottom center;
  transition-duration: 130ms;
}

html[data-motion='off'] .route-cover {
  display: none;
}

@media (prefers-reduced-motion: reduce) {
  .route-cover {
    display: none;
  }
}
</style>
