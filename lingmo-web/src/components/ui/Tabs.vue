<script setup lang="ts">
import { TabsRoot } from 'reka-ui'

const model = defineModel<string>()
</script>

<template>
  <!-- unmountOnHide=false：页签切换保留面板挂载，仅用 hidden 隐藏，避免重挂载导致的骨架闪烁与重复拉数 -->
  <TabsRoot v-model="model" :unmount-on-hide="false" class="w-full">
    <slot />
  </TabsRoot>
</template>
