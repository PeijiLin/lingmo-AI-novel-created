<script setup lang="ts">
/**
 * ????????????????? GraphPanel?????????????
 */
import { useRoute } from 'vue-router'
import AppShell from '@/layouts/AppShell.vue'
import GraphPanel from '@/components/base/GraphPanel.vue'

const route = useRoute()
const bookId = Number(route.params.bookId)
</script>

<template>
  <AppShell>
    <div class="h-[calc(100vh-3.5rem)]">
      <GraphPanel :book-id="bookId" />
    </div>
  </AppShell>
</template>
