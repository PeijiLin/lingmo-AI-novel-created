/**
 * 书籍评论+评分（/book/{bookId}/comment*，C2）
 */
import { http } from '@/utils/http'
import type { BookCommentAddRequest, BookCommentVo, Page } from './types'

/** 评论列表（登录态，mine 标记当前用户所发） */
export function listBookComments(
  bookId: number,
  pageNum = 1,
  pageSize = 20,
  chapterId?: number,
): Promise<Page<BookCommentVo>> {
  return http.get<Page<BookCommentVo>>(`/book/${bookId}/comments`, {
    params: { chapterId, pageNum, pageSize },
  })
}

/** 发表评论（可带整书评分 1-5） */
export function addBookComment(bookId: number, payload: BookCommentAddRequest): Promise<BookCommentVo> {
  return http.post<BookCommentVo>(`/book/${bookId}/comment`, payload)
}

/** 删除自己的评论 */
export function deleteBookComment(commentId: number): Promise<void> {
  return http.delete<void>(`/book/comment/${commentId}`)
}
