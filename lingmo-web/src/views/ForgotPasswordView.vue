<script setup lang="ts">
/**
 * 找回密码（T6 降级版）：无邮件通道时走「申请单」——匿名提交申请编号，
 * 管理员线下重置为临时密码并结案，用户凭编号在此查询处理状态。
 * 页面文案如实说明通道现状，不承诺即时找回。
 */
import { ref } from 'vue'
import { Feather } from 'lucide-vue-next'
import { Button, Input } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { applyPasswordReset, getPasswordResetStatus } from '@/api/auth'
import type { PasswordResetStatusResult } from '@/api/auth'

const toast = useToast()

const username = ref('')
const contact = ref('')
const submitting = ref(false)
const appliedNo = ref('')

async function handleApply() {
  if (!username.value.trim()) {
    toast.warning('请填写账号')
    return
  }
  submitting.value = true
  try {
    const result = await applyPasswordReset({
      username: username.value.trim(),
      contact: contact.value.trim() || undefined,
    })
    appliedNo.value = result.requestNo
    toast.success('申请已提交')
  } catch (err) {
    toast.error('提交失败', err instanceof Error ? err.message : '请稍后重试')
  } finally {
    submitting.value = false
  }
}

const queryNo = ref('')
const querying = ref(false)
const queryStatus = ref<PasswordResetStatusResult['status'] | null>(null)

const STATUS_LABEL: Record<string, string> = {
  PENDING: '待处理',
  PROCESSED: '已处理',
  REJECTED: '已驳回',
  UNKNOWN: '未找到该编号',
}

async function handleQuery() {
  if (!queryNo.value.trim()) {
    toast.warning('请填写申请编号')
    return
  }
  querying.value = true
  try {
    const result = await getPasswordResetStatus(queryNo.value.trim())
    queryStatus.value = result.status
  } catch (err) {
    toast.error('查询失败', err instanceof Error ? err.message : '请稍后重试')
  } finally {
    querying.value = false
  }
}
</script>

<template>
  <div class="flex min-h-screen flex-col items-center justify-center bg-paper px-4 py-10">
    <div class="mb-8 flex flex-col items-center gap-3">
      <span class="flex size-14 items-center justify-center rounded-md bg-ink-indigo font-book text-2xl font-bold text-paper-surface shadow-card">墨</span>
      <div class="text-center">
        <h1 class="font-book text-2xl font-semibold text-ink">找回密码</h1>
        <p class="mt-1 text-xs text-ink-secondary">提交申请后，管理员处理时会通过你留的联系方式告知临时密码</p>
      </div>
    </div>

    <div class="w-full max-w-sm rounded-lg border border-mist-line bg-paper-surface px-6 py-6 shadow-card">
      <form class="space-y-4" @submit.prevent="handleApply">
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">账号</span>
          <Input v-model="username" placeholder="注册时的用户名" autocomplete="username" aria-label="账号" />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">联系方式（选填）</span>
          <Input v-model="contact" placeholder="QQ / 邮箱等管理员能联系到你的方式" aria-label="联系方式（选填）" />
        </label>
        <Button type="submit" variant="cinnabar" class="w-full" size="lg" :loading="submitting">
          <template v-if="!submitting"><Feather class="size-4" />提交申请</template>
        </Button>
      </form>

      <p v-if="appliedNo" class="mt-4 rounded-md border border-mist-line bg-paper px-3 py-2.5 text-xs leading-5 text-ink-secondary">
        申请编号：<span class="font-book font-semibold tracking-wider text-ink">{{ appliedNo }}</span>
        <br />
        请保存好编号。管理员处理后将通过你留的联系方式告知临时密码，你可用编号在下方查询处理状态。
      </p>

      <div class="mt-6 border-t border-mist-line pt-4">
        <p class="text-xs font-medium text-ink">查询处理状态</p>
        <div class="mt-2 flex gap-2">
          <Input v-model="queryNo" placeholder="输入申请编号" aria-label="查询编号" />
          <Button variant="outline" size="sm" class="shrink-0" :loading="querying" @click="handleQuery">查询状态</Button>
        </div>
        <p v-if="queryStatus" class="mt-2 text-xs text-ink-secondary">
          状态：<span class="font-medium text-ink">{{ STATUS_LABEL[queryStatus] }}</span>
        </p>
      </div>

      <div class="mt-5 border-t border-mist-line pt-4 text-center text-xs text-ink-secondary">
        想起密码了？
        <RouterLink to="/login" class="font-medium text-ink-indigo hover:text-cinnabar">返回登录</RouterLink>
      </div>
    </div>

    <p class="mt-6 text-[11px] text-mist">创作 / 阅读 / 展示，同一支笔，同一页纸。</p>
  </div>
</template>
