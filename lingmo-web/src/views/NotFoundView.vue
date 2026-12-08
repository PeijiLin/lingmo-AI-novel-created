<script setup lang="ts">
/**
 * 404：未知路径的兜底页（公开，不要求登录）
 */
import { RouterLink } from 'vue-router'
</script>

<template>
  <div class="flex min-h-screen flex-col items-center justify-center bg-paper px-4 text-center">
    <span class="flex size-14 items-center justify-center rounded-md bg-ink-indigo font-book text-2xl font-bold text-paper-surface shadow-card">墨</span>
    <h1 class="mt-6 font-book text-2xl font-semibold text-ink">这一页没有落笔</h1>
    <p class="mt-2 text-sm text-ink-secondary">地址可能写错了，或者这一页已经被收进旧稿。</p>
    <RouterLink
      to="/"
      class="mt-6 inline-flex h-10 items-center justify-center rounded-md bg-cinnabar px-6 text-sm font-medium text-paper-surface shadow-card transition-colors hover:bg-cinnabar/90"
    >
      回到首页
    </RouterLink>
  </div>
</template>
