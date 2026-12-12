/**
 * 站内通知（/user/notifications）：全部只认登录态本人行。
 */
import { http } from '@/utils/http'
import type { NotificationVo } from './types'

export function listNotifications(limit = 30): Promise<NotificationVo[]> {
  return http.get<NotificationVo[]>('/user/notifications', { params: { limit } })
}

export function getUnreadNotificationCount(): Promise<{ count: number }> {
  return http.get<{ count: number }>('/user/notifications/unread-count')
}

export function markNotificationRead(id: number): Promise<boolean> {
  return http.put<boolean>(`/user/notifications/${id}/read`)
}

export function markAllNotificationsRead(): Promise<number> {
  return http.put<number>('/user/notifications/read-all')
}
