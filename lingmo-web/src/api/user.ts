/**
 * 个人主页（/user/me、/user/update、/author/me、/author/update）
 */
import { http } from '@/utils/http'
import type {
  AuthorProfileUpdateRequest,
  AuthorProfileVo,
  CreationMode,
  UserModelConfigTestRequest,
  UserModelConfigUpsertRequest,
  UserModelConfigVo,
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
