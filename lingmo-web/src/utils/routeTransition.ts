/** 路由转场判定：纸页覆盖只用于一级页面之间，详情页切换不打扰写作。 */

export function isTopLevelPath(path: string): boolean {
  const segments = path.split('?')[0].split('/').filter(Boolean)
  return segments.length === 1
}

export function shouldCover(from: string, to: string): boolean {
  return from !== to && isTopLevelPath(from) && isTopLevelPath(to)
}
