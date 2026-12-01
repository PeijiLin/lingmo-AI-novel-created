import { http } from '@/utils/http'
import type { WorldEventVo } from './types'

export function listWorldEvents(bookId: number): Promise<WorldEventVo[]> {
  return http.get<WorldEventVo[]>(`/world/${bookId}/events`)
}

export type { WorldEventVo }
