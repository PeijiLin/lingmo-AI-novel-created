<!-- src/App.vue：根组件（路由布局由各路由壳承担：PortalLayout / ReaderShell / CreationShell） -->
<template>
  <RouterView />
  <ToastHost />
  <CommandPalette :commands="paletteCommands" />
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
import { ToastHost } from '@/components/ui'
import CommandPalette from '@/components/base/CommandPalette.vue'
import { useMotionPreference } from '@/composables/useMotionPreference'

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
</script>
