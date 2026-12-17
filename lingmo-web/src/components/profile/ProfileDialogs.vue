<script setup lang="ts">
/**
 * 个人主页弹窗群（从 ProfileView 抽出，控行数 ≤500）：
 * 编辑资料 / 修改密码 / 注销账号 / 作者档案。表单和校验留在本组件，
 * 更新后的资料与档案经 v-model 事件回写父页。
 */
import { computed, nextTick, reactive, ref } from 'vue'
import { Button, Combobox, Dialog, FormField, Input, Select } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { changeMyPassword, deleteMyAccount, updateMyAuthorProfile, updateMyProfile } from '@/api/user'
import type { AuthorProfileVo, UserProfileVo } from '@/api/types'
import {
  validateAuthorForm,
  validatePasswordChangeForm,
  validateProfileForm,
  type FieldError,
} from '@/utils/formValidation'

const props = defineProps<{
  profile: UserProfileVo | null
  author: AuthorProfileVo | null
}>()

const emit = defineEmits<{
  'update:profile': [value: UserProfileVo]
  'update:author': [value: AuthorProfileVo]
}>()

const toast = useToast()
const { logout } = useAuth()

function errorFor(errors: FieldError[], field: string): string | undefined {
  return errors.find((e) => e.field === field)?.message
}

async function focusSummary(getRef: () => HTMLElement | null) {
  await nextTick()
  getRef()?.focus()
}

/* ---------------- 用户资料编辑 ---------------- */

const profileOpen = ref(false)
const profileSaving = ref(false)
const profileForm = reactive({ nickName: '', userSex: '' })
const profileErrors = ref<FieldError[]>([])
const profileSummary = ref<HTMLElement | null>(null)
const profileNicknameError = computed(() => errorFor(profileErrors.value, 'nickName'))

function onProfileBlur(field: string) {
  const errs = validateProfileForm(profileForm)
  profileErrors.value = errs.filter((e) => e.field === field)
}

function openProfileEdit() {
  profileForm.nickName = props.profile?.nickName ?? props.profile?.username ?? ''
  profileForm.userSex =
    props.profile?.userSex === 0 || props.profile?.userSex === 1 ? String(props.profile.userSex) : ''
  profileErrors.value = []
  profileOpen.value = true
}

async function saveProfile() {
  profileErrors.value = validateProfileForm(profileForm)
  if (profileErrors.value.length) {
    await focusSummary(() => profileSummary.value)
    return
  }
  const name = profileForm.nickName.trim()
  profileSaving.value = true
  try {
    emit(
      'update:profile',
      await updateMyProfile({
        nickName: name,
        // 空串 = 未设置（后端 null 表示不变更，此处语义为保持未设置）
        userSex: profileForm.userSex === '' ? undefined : Number(profileForm.userSex),
      }),
    )
    profileOpen.value = false
    toast.success('资料已更新')
  } catch (err) {
    toast.error('资料更新失败', err instanceof Error ? err.message : undefined)
  } finally {
    profileSaving.value = false
  }
}

/* ---------------- 修改密码（A6，仅登录态） ---------------- */

const passwordOpen = ref(false)
const passwordSaving = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', checkPassword: '' })
const passwordErrors = ref<FieldError[]>([])
const passwordSummary = ref<HTMLElement | null>(null)
const passwordOldError = computed(() => errorFor(passwordErrors.value, 'oldPassword'))
const passwordNewError = computed(() => errorFor(passwordErrors.value, 'newPassword'))
const passwordCheckError = computed(() => errorFor(passwordErrors.value, 'checkPassword'))

function openPasswordChange() {
  passwordForm.oldPassword = ''
  passwordForm.newPassword = ''
  passwordForm.checkPassword = ''
  passwordErrors.value = []
  passwordOpen.value = true
}

async function savePassword() {
  passwordErrors.value = validatePasswordChangeForm(passwordForm)
  if (passwordErrors.value.length) {
    await focusSummary(() => passwordSummary.value)
    return
  }
  passwordSaving.value = true
  try {
    await changeMyPassword({ ...passwordForm })
    passwordOpen.value = false
    toast.success('密码已修改，请重新登录', '服务端已撤销全部登录令牌，所有设备均已下线')
    // 服务端已撤销全部 Refresh Token：本机会话一并登出，避免拿着将失效的令牌继续操作
    await logout()
  } catch (err) {
    toast.error('修改密码失败', err instanceof Error ? err.message : undefined)
  } finally {
    passwordSaving.value = false
  }
}

/* ---------------- 注销账号（C5，匿名化） ---------------- */

const deleteOpen = ref(false)
const deletePassword = ref('')
const deletingAccount = ref(false)

function openDeleteAccount() {
  deletePassword.value = ''
  deleteOpen.value = true
}

async function confirmDeleteAccount() {
  if (!deletePassword.value.trim()) {
    toast.warning('请输入当前密码')
    return
  }
  deletingAccount.value = true
  try {
    await deleteMyAccount(deletePassword.value)
    deleteOpen.value = false
    toast.success('账号已注销', '你的资料已匿名化，愿纸墨常伴')
    await logout()
  } catch (err) {
    toast.error('注销失败', err instanceof Error ? err.message : undefined)
  } finally {
    deletingAccount.value = false
  }
}

/* ---------------- 作者档案编辑 ---------------- */

const authorOpen = ref(false)
const authorSaving = ref(false)
const authorForm = reactive({
  penName: '',
  workDirection: '',
  email: '',
  telPhone: '',
  chatAccount: '',
})
const authorErrors = ref<FieldError[]>([])
const authorSummary = ref<HTMLElement | null>(null)
const authorPenNameError = computed(() => errorFor(authorErrors.value, 'penName'))
const authorEmailError = computed(() => errorFor(authorErrors.value, 'email'))
const authorPhoneError = computed(() => errorFor(authorErrors.value, 'telPhone'))
/** creatingAuthor = 未开档走首次创建文案 */
const creatingAuthor = computed(() => !props.author)

function onAuthorBlur(field: string) {
  const errs = validateAuthorForm(authorForm)
  authorErrors.value = [
    ...authorErrors.value.filter((e) => e.field !== field),
    ...errs.filter((e) => e.field === field),
  ]
}

function openAuthorEdit() {
  authorForm.penName = props.author?.penName ?? props.profile?.username ?? ''
  authorForm.workDirection = props.author?.workDirection?.trim() ?? ''
  authorForm.email = props.author?.email ?? ''
  authorForm.telPhone = props.author?.telPhone ?? ''
  authorForm.chatAccount = props.author?.chatAccount ?? ''
  authorErrors.value = []
  authorOpen.value = true
}

async function saveAuthor() {
  authorErrors.value = validateAuthorForm(authorForm)
  if (authorErrors.value.length) {
    await focusSummary(() => authorSummary.value)
    return
  }
  const penName = authorForm.penName.trim()
  const wasCreating = creatingAuthor.value
  authorSaving.value = true
  try {
    // 后端 upsert：无档案自动开档；空串字段会清空为 null
    emit(
      'update:author',
      await updateMyAuthorProfile({
        penName,
        workDirection: authorForm.workDirection.trim() || null,
        email: authorForm.email.trim() || null,
        telPhone: authorForm.telPhone.trim() || null,
        chatAccount: authorForm.chatAccount.trim() || null,
      }),
    )
    authorOpen.value = false
    toast.success(wasCreating ? '作者档案已开设' : '作者档案已保存')
  } catch (err) {
    toast.error('作者档案保存失败', err instanceof Error ? err.message : undefined)
  } finally {
    authorSaving.value = false
  }
}

defineExpose({ openProfileEdit, openPasswordChange, openDeleteAccount, openAuthorEdit })
</script>

<template>
  <!-- 编辑资料对话框 -->
  <Dialog
    v-model:open="profileOpen"
    title="编辑资料"
    description="昵称与性别（昵称 1-20 字）。"
    width="sm"
  >
    <form class="space-y-4" @submit.prevent="saveProfile">
      <div
        v-if="profileErrors.length"
        ref="profileSummary"
        role="alert"
        tabindex="-1"
        class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-cinnabar focus-visible:outline-none"
      >
        <p class="font-medium">请修正以下问题：</p>
        <ul class="mt-1 list-disc pl-4">
          <li v-for="e in profileErrors" :key="e.field">{{ e.message }}</li>
        </ul>
      </div>
      <FormField v-slot="field" label="昵称" :error="profileNicknameError">
        <Input
          :id="field.id"
          v-model="profileForm.nickName"
          placeholder="例：执墨君"
          maxlength="20"
          :aria-invalid="field.invalid"
          :aria-describedby="field.describedBy"
          @blur="onProfileBlur('nickName')"
        />
      </FormField>
      <div class="block">
        <span class="mb-1.5 block text-xs font-medium text-ink">性别</span>
        <Select
          v-model="profileForm.userSex"
          :options="[
            { label: '男', value: '0' },
            { label: '女', value: '1' },
          ]"
          placeholder="未设置"
          width-class="w-36"
        />
      </div>
    </form>
    <template #footer>
      <Button variant="ghost" @click="profileOpen = false">取消</Button>
      <Button variant="default" :loading="profileSaving" @click="saveProfile">保存</Button>
    </template>
  </Dialog>

  <!-- 修改密码对话框（A6） -->
  <Dialog
    v-model:open="passwordOpen"
    title="修改密码"
    description="验证旧密码后设置新密码（6-64 位）；成功后所有设备均需重新登录。"
    width="sm"
  >
    <form class="space-y-4" @submit.prevent="savePassword">
      <div
        v-if="passwordErrors.length"
        ref="passwordSummary"
        role="alert"
        tabindex="-1"
        class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-cinnabar focus-visible:outline-none"
      >
        <p class="font-medium">请修正以下问题：</p>
        <ul class="mt-1 list-disc pl-4">
          <li v-for="e in passwordErrors" :key="e.field">{{ e.message }}</li>
        </ul>
      </div>
      <FormField v-slot="field" label="旧密码" required :error="passwordOldError">
        <Input
          :id="field.id"
          v-model="passwordForm.oldPassword"
          type="password"
          autocomplete="current-password"
          :aria-invalid="field.invalid"
          :aria-describedby="field.describedBy"
        />
      </FormField>
      <FormField v-slot="field" label="新密码" required :error="passwordNewError">
        <Input
          :id="field.id"
          v-model="passwordForm.newPassword"
          type="password"
          autocomplete="new-password"
          maxlength="64"
          :aria-invalid="field.invalid"
          :aria-describedby="field.describedBy"
        />
      </FormField>
      <FormField v-slot="field" label="确认新密码" required :error="passwordCheckError">
        <Input
          :id="field.id"
          v-model="passwordForm.checkPassword"
          type="password"
          autocomplete="new-password"
          maxlength="64"
          :aria-invalid="field.invalid"
          :aria-describedby="field.describedBy"
        />
      </FormField>
    </form>
    <template #footer>
      <Button variant="ghost" :disabled="passwordSaving" @click="passwordOpen = false">取消</Button>
      <Button variant="default" :loading="passwordSaving" @click="savePassword">确认修改</Button>
    </template>
  </Dialog>

  <!-- 注销账号对话框（C5）：当前密码确认 + 匿名化后果明示，确认后强制登出 -->
  <Dialog
    v-model:open="deleteOpen"
    title="注销账号"
    description="此操作不可撤销。"
    width="sm"
  >
    <div class="space-y-4">
      <p class="rounded-md border border-cinnabar/30 bg-cinnabar/8 px-3 py-2 text-xs leading-5 text-ink">
        注销后：账号名、昵称、笔名将被匿名化，头像与联系方式清除，账户余额清零，全部登录态撤销；
        已发布的作品将保留并以匿名作者名义公开展示。如需彻底删除作品内容，请先在创作台处理后再注销。
      </p>
      <FormField v-slot="field" label="当前密码" required>
        <Input
          :id="field.id"
          v-model="deletePassword"
          type="password"
          autocomplete="current-password"
          data-delete-password
          aria-label="当前密码"
        />
      </FormField>
    </div>
    <template #footer>
      <Button variant="ghost" :disabled="deletingAccount" @click="deleteOpen = false">取消</Button>
      <Button
        variant="cinnabar"
        :loading="deletingAccount"
        data-confirm-delete-account
        @click="confirmDeleteAccount"
      >
        确认注销
      </Button>
    </template>
  </Dialog>

  <!-- 作者档案对话框 -->
  <Dialog
    v-model:open="authorOpen"
    title="作者档案"
    description="笔名必填（1-20 字）；其余留空表示不设置。"
    width="md"
  >
    <form class="space-y-4" @submit.prevent="saveAuthor">
      <div
        v-if="authorErrors.length"
        ref="authorSummary"
        role="alert"
        tabindex="-1"
        class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-cinnabar focus-visible:outline-none"
      >
        <p class="font-medium">请修正以下问题：</p>
        <ul class="mt-1 list-disc pl-4">
          <li v-for="e in authorErrors" :key="e.field">{{ e.message }}</li>
        </ul>
      </div>
      <FormField v-slot="field" label="笔名" required :error="authorPenNameError">
        <Input
          :id="field.id"
          v-model="authorForm.penName"
          placeholder="例：执墨君"
          maxlength="20"
          :aria-invalid="field.invalid"
          :aria-describedby="field.describedBy"
          @blur="onAuthorBlur('penName')"
        />
      </FormField>
      <div class="block">
        <span class="mb-1.5 block text-xs font-medium text-ink">创作方向</span>
        <Combobox
          v-model="authorForm.workDirection"
          :options="[
            { label: '男频', value: '男频' },
            { label: '女频', value: '女频' },
            { label: '无特定方向', value: '无特定方向' },
          ]"
          placeholder="选择或输入自定义方向（可留空）"
          maxlength="20"
        />
      </div>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="field" label="电子邮箱" :error="authorEmailError">
          <Input
            :id="field.id"
            v-model="authorForm.email"
            placeholder="name@example.com"
            maxlength="64"
            :aria-invalid="field.invalid"
            :aria-describedby="field.describedBy"
            @blur="onAuthorBlur('email')"
          />
        </FormField>
        <FormField v-slot="field" label="联系电话" :error="authorPhoneError">
          <Input
            :id="field.id"
            v-model="authorForm.telPhone"
            placeholder="可选"
            maxlength="20"
            :aria-invalid="field.invalid"
            :aria-describedby="field.describedBy"
            @blur="onAuthorBlur('telPhone')"
          />
        </FormField>
      </div>
      <FormField v-slot="field" label="社交账号">
        <Input
          :id="field.id"
          v-model="authorForm.chatAccount"
          placeholder="可选（微信 / QQ 等）"
          maxlength="64"
        />
      </FormField>
    </form>
    <template #footer>
      <Button variant="ghost" @click="authorOpen = false">取消</Button>
      <Button variant="default" :loading="authorSaving" @click="saveAuthor">
        {{ creatingAuthor ? '开档' : '保存' }}
      </Button>
    </template>
  </Dialog>
</template>
