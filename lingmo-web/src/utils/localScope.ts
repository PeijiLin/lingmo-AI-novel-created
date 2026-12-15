/**
 * 本地阅读数据按用户命名空间隔离（DEF-08，2026-12-15 测试修复）。
 *
 * 同一浏览器多账号先后登录时，阅读进度/读完标记/批注等本地账本必须各归各：
 * 登录态有 userId 时 key 带 `u{userId}:` 前缀，游客用 `guest:` 前缀，互不可见。
 * 兼容迁移：
 * - 旧的无前缀 key 由首个访问它的作用域认领（读入当前作用域后删除旧 key，只迁一次）；
 * - 登录时把游客作用域的数据并入该用户作用域，匿名阅读后登录不丢进度。
 */
import { getUserId } from '@/utils/token'

export const GUEST_SCOPE = 'guest'

export function userScope(): string {
  const id = getUserId()
  return id != null && Number.isInteger(id) && id > 0 ? `u${id}` : GUEST_SCOPE
}

export function scopedKey(base: string): string {
  return `${userScope()}:${base}`
}

/** 读用户作用域值；当前作用域缺失时认领旧的无前缀 key（迁移后删除旧 key） */
export function scopedGetItem(base: string, storage: Storage = localStorage): string | null {
  try {
    const key = scopedKey(base)
    const scoped = storage.getItem(key)
    if (scoped != null) return scoped
    const legacy = storage.getItem(base)
    if (legacy != null) {
      storage.setItem(key, legacy)
      storage.removeItem(base)
      return legacy
    }
    return null
  } catch {
    return null
  }
}

export function scopedSetItem(base: string, value: string, storage: Storage = localStorage): void {
  try {
    storage.setItem(scopedKey(base), value)
  } catch {
    /* 存储不可用时静默降级 */
  }
}

export function scopedRemoveItem(base: string, storage: Storage = localStorage): void {
  try {
    storage.removeItem(scopedKey(base))
  } catch {
    /* ignore */
  }
}

/**
 * 登录后调用：把 `guest:` 作用域的本地数据并入当前用户作用域（目标已有值则不覆盖），
 * 然后清掉游客副本，避免下一个账号再看到。返回迁移的 key 数（便于日志/测试）。
 */
export function migrateGuestScope(storage: Storage = localStorage): number {
  const scope = userScope()
  if (scope === GUEST_SCOPE) return 0
  const prefix = `${GUEST_SCOPE}:`
  const moved: string[] = []
  try {
    const keys: string[] = []
    for (let i = 0; i < storage.length; i++) {
      const key = storage.key(i)
      if (key && key.startsWith(prefix)) keys.push(key)
    }
    for (const key of keys) {
      const base = key.slice(prefix.length)
      const target = `${scope}:${base}`
      const value = storage.getItem(key)
      if (value != null && storage.getItem(target) == null) {
        storage.setItem(target, value)
      }
      moved.push(key)
    }
    for (const key of moved) storage.removeItem(key)
  } catch {
    /* 存储不可用时静默降级 */
  }
  return moved.length
}
