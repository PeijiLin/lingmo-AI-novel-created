<script setup lang="ts">
/**
 * 门户常驻布局：AppShell 只挂载一次，一级页面切换不卸载/重建壳层，消除整页闪烁。
 * 仅门户一级页面进入 KeepAlive；带 id 的详情/创作页按路径重新挂载，数据保持新鲜。
 */
import { RouterView } from 'vue-router'
import AppShell from './AppShell.vue'

/** 与门户一级页面 SFC 文件名一致（Vue 会以文件名作为组件 name/__name） */
const keepAliveNames = [
  'WorkbenchView',
  'Bookshelf',
  'Discover',
  'RankingView',
  'KnowledgeBaseListView',
  'ProfileView',
]
</script>

<template>
  <AppShell>
    <RouterView v-slot="{ Component, route }">
      <KeepAlive :include="keepAliveNames">
        <component :is="Component" :key="route.path" />
      </KeepAlive>
    </RouterView>
  </AppShell>
</template>
