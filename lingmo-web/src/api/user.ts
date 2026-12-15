/**
 * 个人主页（/user/me、/user/update、/author/me、/author/update）
 */
import { http } from '@/utils/http'
import type {
  AuthorProfileUpdateRequest,
  AuthorFollowStatusVo,
  AuthorProfileVo,
  AuthorPublicVo,
  CreationMode,
  UserChangePasswordRequest,
  UserModelConfigTestRequest,
  UserModelConfigUpsertRequest,
  UserModelConfigVo,
  UserModelFeatureStatus,
  UserModelTestResult,
  UserProfileUpdateRequest,
  UserProfileVo,
} from './types'

/** 当前登录用户资料（不含密码） */
export function getMyProfile(): Promise<UserProfileVo> {
  return http.get<UserProfileVo>('/user/me')
}

/** 更新用户资料（昵称/性别；空字段不变更） */
export function updateMyProfile(payload: UserProfileUpdateRequest): Promise<UserProfileVo> {
  return http.put<UserProfileVo>('/user/update', payload)
}

/** 登录态修改密码（A6：成功后服务端已撤销全部 Refresh Token，调用方应强制重新登录） */
export function changeMyPassword(payload: UserChangePasswordRequest): Promise<void> {
  return http.put<void>('/user/password', payload)
}

/** 作者公开主页（C3，公开读：仅已发布作品） */
export function getAuthorPublic(authorId: number): Promise<AuthorPublicVo> {
  return http.get<AuthorPublicVo>(`/author/${authorId}/public`)
}

/** 关注作者（T11，幂等）：返回最新关注状态与粉丝数 */
export function followAuthor(authorId: number): Promise<AuthorFollowStatusVo> {
  return http.post<AuthorFollowStatusVo>(`/author/${authorId}/follow`)
}

/** 取关作者（T11，幂等） */
export function unfollowAuthor(authorId: number): Promise<AuthorFollowStatusVo> {
  return http.delete<AuthorFollowStatusVo>(`/author/${authorId}/follow`)
}

/** 当前用户对该作者的关注状态（T11） */
export function getAuthorFollowStatus(authorId: number): Promise<AuthorFollowStatusVo> {
  return http.get<AuthorFollowStatusVo>(`/author/${authorId}/follow-status`)
}

/** 上传/替换头像（C5：multipart 字段 file，返回更新后的用户资料） */
export function uploadAvatar(file: File): Promise<UserProfileVo> {
  const form = new FormData()
  form.append('file', file)
  return http.request<UserProfileVo>('PUT', '/user/avatar', { body: form })
}

/** 注销账号（C5：须以当前密码确认，成功后服务端已撤销全部登录态，调用方应登出） */
export function deleteMyAccount(password: string): Promise<void> {
  return http.delete<void>('/user/account', { body: { password } })
}

/** 当前用户作者档案（未开档时后端 data 为 null） */
export function getMyAuthorProfile(): Promise<AuthorProfileVo | null> {
  return http.get<AuthorProfileVo | null>('/author/me')
}

/** 更新（或首次创建）作者档案（笔名必填） */
export function updateMyAuthorProfile(payload: AuthorProfileUpdateRequest): Promise<AuthorProfileVo> {
  return http.put<AuthorProfileVo>('/author/update', payload)
}

/* ---------------- 我的大模型（按档位自配） ---------------- */

/** 四档模型配置总览（未配档位 configured=false，前端展示为平台默认） */
export function listMyModelConfigs(): Promise<UserModelConfigVo[]> {
  return http.get<UserModelConfigVo[]>('/user/model-configs')
}

/** 自配能力状态（DEF-03 前端预检：未启用时置灰配置入口） */
export function getMyModelStatus(): Promise<UserModelFeatureStatus> {
  return http.get<UserModelFeatureStatus>('/user/model-configs/status')
}

/** 按档位保存（apiKey 留空表示保持已存 Key 不变） */
export function saveMyModelConfig(
  tier: CreationMode,
  payload: UserModelConfigUpsertRequest,
): Promise<UserModelConfigVo> {
  return http.put<UserModelConfigVo>(`/user/model-configs/${tier}`, payload)
}

/** 删除某档位配置（恢复平台默认） */
export function deleteMyModelConfig(tier: CreationMode): Promise<void> {
  return http.delete<void>(`/user/model-configs/${tier}`)
}

/** 测试连接（可测未保存草稿），不落库 */
export function testMyModelConfig(payload: UserModelConfigTestRequest): Promise<UserModelTestResult> {
  return http.post<UserModelTestResult>('/user/model-configs/test', payload)
}
