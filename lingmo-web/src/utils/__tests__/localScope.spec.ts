import { beforeEach, describe, expect, it } from 'vitest'
import {
  GUEST_SCOPE,
  migrateGuestScope,
  scopedGetItem,
  scopedKey,
  scopedSetItem,
  userScope,
} from '../localScope'

describe('localScope 按用户隔离本地阅读数据（DEF-08）', () => {
  beforeEach(() => localStorage.clear())

  it('游客与登录态的 key 前缀不同', () => {
    expect(userScope()).toBe(GUEST_SCOPE)
    localStorage.setItem('novel_immersion_user_id', '9')
    expect(userScope()).toBe('u9')
    expect(scopedKey('novel_read_progress')).toBe('u9:novel_read_progress')
    localStorage.removeItem('novel_immersion_user_id')
  })

  it('首次访问认领旧的无前缀 key 后删除旧 key', () => {
    localStorage.setItem('novel_read_progress', '{"1:2":{}}')
    expect(scopedGetItem('novel_read_progress')).toBe('{"1:2":{}}')
    expect(localStorage.getItem('guest:novel_read_progress')).toBe('{"1:2":{}}')
    expect(localStorage.getItem('novel_read_progress')).toBeNull()
  })

  it('登录时把游客数据并入用户作用域，且不覆盖已有值', () => {
    localStorage.setItem('guest:novel_read_progress', 'guest-data')
    localStorage.setItem('guest:novel_finished_books', '{}')
    localStorage.setItem('u9:novel_read_progress', 'existing')
    localStorage.setItem('novel_immersion_user_id', '9')

    expect(migrateGuestScope()).toBe(2)
    expect(localStorage.getItem('u9:novel_read_progress')).toBe('existing')
    expect(localStorage.getItem('u9:novel_finished_books')).toBe('{}')
    expect(localStorage.getItem('guest:novel_read_progress')).toBeNull()
  })

  it('作用域隔离：不同用户的同名 key 互不可见', () => {
    localStorage.setItem('novel_immersion_user_id', '9')
    scopedSetItem('novel_read_progress', 'for-user-9')
    localStorage.setItem('novel_immersion_user_id', '10')
    expect(scopedGetItem('novel_read_progress')).toBeNull()
    localStorage.setItem('novel_immersion_user_id', '9')
    expect(scopedGetItem('novel_read_progress')).toBe('for-user-9')
  })
})
