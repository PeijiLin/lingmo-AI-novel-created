import { describe, expect, it } from 'vitest'
import {
  validateAuthorForm,
  validateEmail,
  validateNickname,
  validatePasswordChangeForm,
  validatePenName,
  validatePhone,
  validateProfileForm,
} from '../formValidation'

describe('name validators', () => {
  it('拒绝纯空白与超长名称', () => {
    expect(validateNickname('   ')).not.toBeNull()
    expect(validatePenName('   ')).not.toBeNull()
    expect(validateNickname('一'.repeat(21))).not.toBeNull()
    expect(validatePenName('一'.repeat(21))).not.toBeNull()
  })

  it('接受 20 字以内的名称', () => {
    expect(validateNickname('一'.repeat(20))).toBeNull()
    expect(validatePenName('执墨君')).toBeNull()
  })
})

describe('optional contact validators', () => {
  it('空值视为未设置，通过校验', () => {
    expect(validateEmail('')).toBeNull()
    expect(validatePhone('')).toBeNull()
  })

  it('拒绝非法格式并接受合法格式', () => {
    expect(validateEmail('abc')).not.toBeNull()
    expect(validateEmail('a@b.com')).toBeNull()
    expect(validatePhone('123')).not.toBeNull()
    expect(validatePhone('13800138000')).toBeNull()
  })
})

describe('form validators', () => {
  it('汇总字段级错误', () => {
    expect(validateProfileForm({ nickName: '' })).toEqual([
      { field: 'nickName', message: '昵称不能为空' },
    ])
    const errors = validateAuthorForm({ penName: ' ', email: 'abc', telPhone: '123' })
    expect(errors.map((e) => e.field)).toEqual(['penName', 'email', 'telPhone'])
  })

  it('合法表单无错误', () => {
    expect(validateProfileForm({ nickName: '执墨君' })).toEqual([])
    expect(validateAuthorForm({ penName: '执墨君', email: '', telPhone: '' })).toEqual([])
  })
})

describe('password change validator', () => {
  it('空旧密码/空新密码/短新密码分别报错', () => {
    expect(validatePasswordChangeForm({ oldPassword: '', newPassword: 'NewPass456!', checkPassword: 'NewPass456!' }))
      .toEqual([{ field: 'oldPassword', message: '请输入旧密码' }])
    expect(validatePasswordChangeForm({ oldPassword: 'OldPass123!', newPassword: '', checkPassword: '' })
      .map((e) => e.field)).toContain('newPassword')
    expect(validatePasswordChangeForm({ oldPassword: 'OldPass123!', newPassword: '短5位', checkPassword: '短5位' }))
      .toEqual([{ field: 'newPassword', message: '新密码长度须为 6-64 位' }])
    expect(validatePasswordChangeForm({ oldPassword: 'OldPass123!', newPassword: 'a'.repeat(65), checkPassword: 'a'.repeat(65) })
      .map((e) => e.field)).toEqual(['newPassword'])
  })

  it('新密码与旧密码相同、确认不一致分别报错', () => {
    expect(validatePasswordChangeForm({ oldPassword: 'OldPass123!', newPassword: 'OldPass123!', checkPassword: 'OldPass123!' }))
      .toEqual([{ field: 'newPassword', message: '新密码不能与旧密码相同' }])
    expect(validatePasswordChangeForm({ oldPassword: 'OldPass123!', newPassword: 'NewPass456!', checkPassword: 'OtherPass789!' }))
      .toEqual([{ field: 'checkPassword', message: '两次输入的新密码不一致' }])
  })

  it('合法改密表单无错误', () => {
    expect(validatePasswordChangeForm({ oldPassword: 'OldPass123!', newPassword: 'NewPass456!', checkPassword: 'NewPass456!' }))
      .toEqual([])
  })
})
