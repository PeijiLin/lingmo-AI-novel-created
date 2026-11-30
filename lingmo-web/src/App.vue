<!-- src/App.vue：根组件（所有页面自带纸墨壳 / 独立布局，此处仅挂载） -->
<template>
  <RouterView />
  <ToastHost />
</template>

<script setup lang="ts">
import { ToastHost } from '@/components/ui'
import { useMotionPreference } from '@/composables/useMotionPreference'

// 首屏即写入 html[data-motion]，避免动效开关刷新后延迟一帧才生效
useMotionPreference()
</script>