<script setup lang="ts">
/**
 * 登录（文房表单 · 纸墨）
 */
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Eye, EyeOff, Feather } from 'lucide-vue-next'
import { Button, FormField, Input } from '@/components/ui'
import { useAuth } from '@/composables/useAuth'
import { useToast } from '@/composables/useToast'
import { isAuthenticated } from '@/utils/token'
import { safeRedirect } from '@/utils/redirect'

const router = useRouter()
const route = useRoute()
const toast = useToast()
const { login } = useAuth()

const account = ref('')
const password = ref('')
const submitting = ref(false)
const showPassword = ref(false)

async function handleLogin() {
  if (!account.value.trim()) {
    toast.warning('请输入账号')
    return
  }
  if (!password.value) {
    toast.warning('请输入密码')
    return
  }
  submitting.value = true
  try {
    await login(account.value.trim(), password.value)
    toast.success('欢迎回来')
    router.replace(safeRedirect(route.query.redirect))
  } catch (err) {
    toast.error('登录失败', err instanceof Error ? err.message : '请检查账号与密码')
  } finally {
    submitting.value = false
  }
}

// 已登录用户不留在登录页
onMounted(() => {
  if (isAuthenticated() && !route.query.redirect) router.replace('/workbench')
})
</script>

<template>
  <div class="flex min-h-screen flex-col items-center justify-center bg-paper px-4">
    <!-- 品牌 -->
    <div class="mb-8 flex flex-col items-center gap-3">
      <span class="flex size-14 items-center justify-center rounded-md bg-ink-indigo font-book text-2xl font-bold text-paper-surface shadow-card">墨</span>
      <div class="text-center">
        <h1 class="font-book text-2xl font-semibold text-ink">灵墨</h1>
        <p class="mt-1 text-xs text-ink-secondary">AI 小说创作平台 · 落笔成书</p>
      </div>
    </div>

    <!-- 文房卡片 -->
    <div class="w-full max-w-sm rounded-lg border border-mist-line bg-paper-surface px-6 py-6 shadow-card">
      <form class="space-y-4" @submit.prevent="handleLogin">
        <FormField v-slot="{ id }" label="账号">
          <Input :id="id" v-model="account" placeholder="用户名或邮箱" autocomplete="username" />
        </FormField>
        <FormField v-slot="{ id }" label="密码">
          <div class="relative">
            <Input :id="id" v-model="password" :type="showPassword ? 'text' : 'password'" placeholder="请输入密码" autocomplete="current-password" />
            <button
              type="button"
              class="absolute right-2 top-1/2 inline-flex size-7 -translate-y-1/2 items-center justify-center rounded-sm text-ink-tertiary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              :aria-label="showPassword ? '隐藏密码' : '显示密码'"
              @click="showPassword = !showPassword"
            >
              <EyeOff v-if="showPassword" class="size-4" aria-hidden="true" />
              <Eye v-else class="size-4" aria-hidden="true" />
            </button>
          </div>
        </FormField>
        <div class="flex justify-end">
          <RouterLink to="/forgot-password" class="text-xs text-ink-secondary transition-colors hover:text-ink-indigo">
            忘记密码？
          </RouterLink>
        </div>
        <Button type="submit" variant="default" class="w-full" size="lg" :loading="submitting">
          <template v-if="!submitting"><Feather class="size-4" />登录</template>
        </Button>
      </form>

      <div class="mt-5 border-t border-mist-line pt-4 text-center text-xs text-ink-secondary">
        还没有账号？
        <RouterLink to="/register" class="font-medium text-ink-indigo hover:text-ink">读者转作者，立即注册</RouterLink>
      </div>
    </div>

    <p class="mt-6 text-caption text-ink-tertiary">创作 / 阅读 / 展示，同一支笔，同一页纸。</p>
  </div>
</template>