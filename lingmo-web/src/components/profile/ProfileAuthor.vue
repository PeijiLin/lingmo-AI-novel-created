<script setup lang="ts">
import { Copy, Feather, Mail, MessageCircle, PenLine, Phone, Ticket } from 'lucide-vue-next'
import { Badge, Button, Card } from '@/components/ui'
import type { AuthorProfileVo } from '@/api/types'

defineProps<{
  author: AuthorProfileVo | null
  directionText: string
  createdAt: string
  clipboardFailed: boolean
}>()

const emit = defineEmits<{
  (e: 'edit'): void
  (e: 'copy', code?: string | null): void
}>()
</script>

<template>
  <Card>
    <template #title>作者档案</template>
    <template #description>笔名将用于作品署名与展示页作者栏。</template>
    <template #action>
      <Button variant="outline" size="sm" @click="emit('edit')">
        <PenLine class="size-3.5" />
        {{ author ? '编辑档案' : '开设档案' }}
      </Button>
    </template>

    <div v-if="author">
      <!-- 笔名行 -->
      <div class="flex flex-wrap items-center gap-3 border-b border-mist-line pb-4">
        <span class="font-book text-2xl font-semibold text-ink">{{ author.penName || '未署笔名' }}</span>
        <Badge :variant="author.workDirection?.trim() ? 'default' : 'mist'">
          {{ directionText }}
        </Badge>
        <span class="text-caption text-ink-tertiary">开档于 {{ createdAt }}</span>
      </div>

      <!-- 联络方式 -->
      <div class="mt-4 grid gap-px overflow-hidden rounded-md border border-mist-line bg-mist-line sm:grid-cols-2">
        <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
          <Mail class="mt-0.5 size-4 shrink-0 text-ink-tertiary" />
          <div class="min-w-0">
            <p class="text-caption text-ink-tertiary">电子邮箱</p>
            <p class="mt-0.5 break-all text-body text-ink">{{ author.email || '—' }}</p>
          </div>
        </div>
        <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
          <Phone class="mt-0.5 size-4 shrink-0 text-ink-tertiary" />
          <div class="min-w-0">
            <p class="text-caption text-ink-tertiary">联系电话</p>
            <p class="mt-0.5 break-all text-body text-ink">{{ author.telPhone || '—' }}</p>
          </div>
        </div>
        <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
          <MessageCircle class="mt-0.5 size-4 shrink-0 text-ink-tertiary" />
          <div class="min-w-0">
            <p class="text-caption text-ink-tertiary">社交账号</p>
            <p class="mt-0.5 break-all text-body text-ink">{{ author.chatAccount || '—' }}</p>
          </div>
        </div>
        <div class="flex items-start gap-3 bg-paper-surface px-4 py-3">
          <Ticket class="mt-0.5 size-4 shrink-0 text-ink-tertiary" />
          <div class="min-w-0 flex-1">
            <p class="text-caption text-ink-tertiary">邀请码</p>
            <div class="mt-1 flex items-center gap-2">
              <span class="break-all font-book text-body tracking-wider text-ink">{{ author.inviteCode || '—' }}</span>
              <button
                v-if="author.inviteCode"
                type="button"
                class="rounded-sm p-1 text-ink-tertiary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                aria-label="复制邀请码"
                @click="emit('copy', author.inviteCode)"
              >
                <Copy class="size-3.5" />
              </button>
            </div>
            <p v-if="clipboardFailed && author.inviteCode" class="mt-1 text-caption text-cinnabar">
              请手动选中复制：<span class="select-all font-book tracking-wider">{{ author.inviteCode }}</span>
            </p>
            <p class="mt-1 text-caption leading-4 text-ink-tertiary">
              分享给朋友即可；注册时填写邀请码的功能即将开放。
            </p>
          </div>
        </div>
      </div>
    </div>

    <!-- 空态：未开档 -->
    <div v-else class="flex flex-col items-center gap-4 py-12 text-center">
      <span class="flex size-12 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
        <Feather class="size-6" />
      </span>
      <div>
        <p class="font-book text-body-lg font-semibold text-ink">尚未开设作者档案</p>
        <p class="mt-1 text-body-sm leading-relaxed text-ink-secondary">
          定下笔名与联络方式，作品署名将随之生效；创建作品时也会自动开档。
        </p>
      </div>
      <Button variant="default" @click="emit('edit')">
        <PenLine class="size-4" />
        开设作者档案
      </Button>
    </div>
  </Card>
</template>
