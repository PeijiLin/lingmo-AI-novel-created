/** 书架相关的纯计算：在读计数只认书架上真实存在的书，不认本地残留进度。 */

export interface BookshelfBookLike {
  id?: number | null
}

export function countReadingBooks(
  books: BookshelfBookLike[],
  progress: Record<number, number>,
): number {
  return books.reduce((count, book) => {
    return book.id != null && progress[book.id] ? count + 1 : count
  }, 0)
}
