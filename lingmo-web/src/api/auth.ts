/**
 * 认证（/user/*）
 * 刷新逻辑在 utils/http.ts（单飞队列），此处仅登录/注册/登出。
 */
import { http } from '@/utils/http'
import { setAuthorId, clearTokens, getAccessToken } from '@/utils/token'
import type { LoginResult } from './types'

export interface LoginPayload {
  account: string
  password: string
}

export async function login(payload: LoginPayload): Promise<LoginResult> {
  const data = await http.post<LoginResult & Record<string, unknown>>('/user/login', payload)
  const result: LoginResult = {
    access_token: String(data.access_token ?? ''),
    refresh_token: String(data.refresh_token ?? ''),
    userId: Number(data.userId),
  }
  // 令牌落库与游客数据迁移统一在 stores/user.ts 的 login action，避免两处写 userId 导致迁移判断失效
  return result
}

export async function register(payload: LoginPayload & { checkPassword: string }): Promise<number> {
  return http.post<number>('/user/register', payload)
}

export interface PasswordResetApplyPayload {
  username: string
  contact?: string
}

export interface PasswordResetApplyResult {
  requestNo: string
}

export interface PasswordResetStatusResult {
  status: 'PENDING' | 'PROCESSED' | 'REJECTED' | 'UNKNOWN'
}

/** 找回密码申请（T6 降级版）：匿名提交，后端防枚举恒返编号 */
export async function applyPasswordReset(payload: PasswordResetApplyPayload): Promise<PasswordResetApplyResult> {
  return http.post<PasswordResetApplyResult>('/user/password-reset/apply', payload)
}

/** 按申请编号查处理状态：PENDING 待处理 / PROCESSED 已处理 / REJECTED 已驳回 / UNKNOWN 未找到 */
export async function getPasswordResetStatus(requestNo: string): Promise<PasswordResetStatusResult> {
  return http.get<PasswordResetStatusResult>(`/user/password-reset/status/${encodeURIComponent(requestNo)}`)
}

export async function logout(): Promise<void> {
  const token = getAccessToken()
  if (!token) return
  try {
    // 后端 @RequestHeader("Authorization")：http 层已自动注入 Bearer 头
    await http.post<unknown>('/user/logout')
  } finally {
    clearTokens()
    setAuthorId(null)
  }
}
