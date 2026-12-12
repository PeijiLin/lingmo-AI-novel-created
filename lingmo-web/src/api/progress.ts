/**
 * 阅读进度/批注上云（/book/{bookId}/progress|annotations，C4）
 */
import { http } from '@/utils/http'
import type {
  CloudAnnotationUpsertRequest,
  CloudAnnotationVo,
  ContinueReadingVo,
  ReadProgressPutRequest,
  ReadProgressVo,
} from './types'

/** 本人全部云端进度（继续阅读列表，按更新时间倒序，已删书已过滤） */
export function listMyBookProgress(): Promise<ContinueReadingVo[]> {
  return http.get<ContinueReadingVo[]>('/book/progress/my')
}

/** 拉云端进度（无记录时 data 为 null） */
export function getBookProgress(bookId: number): Promise<ReadProgressVo | null> {
  return http.get<ReadProgressVo | null>(`/book/${bookId}/progress`)
}

/** 保存云端进度（upsert；finished=true 盖读完章，已盖不回退） */
export function saveBookProgress(bookId: number, payload: ReadProgressPutRequest): Promise<void> {
  return http.put<void>(`/book/${bookId}/progress`, payload)
}

/** 拉本人在本书的全部云端批注 */
export function listCloudAnnotations(bookId: number): Promise<CloudAnnotationVo[]> {
  return http.get<CloudAnnotationVo[]>(`/book/${bookId}/annotations`)
}

/** 同步一条批注（按 clientId 幂等 upsert） */
export function upsertCloudAnnotation(bookId: number, payload: CloudAnnotationUpsertRequest): Promise<void> {
  return http.post<void>(`/book/${bookId}/annotations`, payload)
}

/** 删除一条云端批注（按 clientId） */
export function deleteCloudAnnotation(bookId: number, clientId: string): Promise<void> {
  return http.delete<void>(`/book/${bookId}/annotations/${encodeURIComponent(clientId)}`)
}
