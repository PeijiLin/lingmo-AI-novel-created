/** 把文本保存为本地 .txt（AI 生成结果的离线留档）。 */
export function downloadTextFile(filename: string, content: string): void {
  const safeName = (filename || 'draft').replace(/[\\/:*?"<>|]/g, '-').trim() || 'draft'
  const name = safeName.toLowerCase().endsWith('.txt') ? safeName : `${safeName}.txt`
  const blob = new Blob([content], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.style.display = 'none'
  document.body.appendChild(link)
  link.click()
  link.remove()
  // 部分浏览器点击后立即 revoke 会取消下载，延后释放
  setTimeout(() => URL.revokeObjectURL(url), 0)
}
