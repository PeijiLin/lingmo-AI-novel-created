<script setup lang="ts">
import { KeyRound } from 'lucide-vue-next'
import { Button, Card } from '@/components/ui'

const emit = defineEmits<{
  (e: 'change-password'): void
  (e: 'delete-account'): void
}>()
</script>

<template>
  <Card>
    <template #title>账号安全</template>
    <template #action>
      <span class="flex items-center gap-2">
        <Button variant="outline" size="sm" @click="emit('change-password')">
          <KeyRound class="size-3.5" />
          修改密码
        </Button>
        <Button variant="ghost" size="sm" class="text-cinnabar" data-delete-account-open @click="emit('delete-account')">
          注销账号
        </Button>
      </span>
    </template>
    <p class="text-body leading-6 text-ink-secondary">
      修改密码后，服务端会撤销该账号的全部登录令牌，所有设备都需要用新密码重新登录。
    </p>
  </Card>
</template>
