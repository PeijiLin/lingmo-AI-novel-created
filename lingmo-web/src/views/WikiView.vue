<script setup lang="ts">
/**
 * Wiki ??????????????? WikiPanel???????????????????
 */
import { useRoute } from 'vue-router'
import WikiPanel from '@/components/base/WikiPanel.vue'

const route = useRoute()
const bookId = Number(route.params.bookId)
</script>

<template>
  <div class="h-[calc(100vh-3.5rem)]">
    <WikiPanel :book-id="bookId" />
  </div>
</template>
