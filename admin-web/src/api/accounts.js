import request from './request.js'

const timeoutMs = 45000

export function listAdminUsers(token, { q = '', role, enabled, page = 1, pageSize = 20 } = {}, signal) {
  const params = new URLSearchParams({ q, page: String(page), pageSize: String(pageSize) })
  if (role) params.set('role', role)
  if (enabled === true || enabled === false) params.set('enabled', String(enabled))
  return request({ url: `/campusai/admin/users?${params}`, token, signal, timeoutMs })
}

export function updateAdminUser(token, userId, patch) {
  return request({
    url: `/campusai/admin/users/${encodeURIComponent(userId)}`,
    method: 'patch',
    token,
    data: patch,
    timeoutMs,
  })
}

export function changePassword(token, oldPassword, newPassword) {
  return request({
    url: '/campusai/profile/password',
    method: 'put',
    token,
    data: { oldPassword, newPassword },
    timeoutMs,
  })
}

export function createTeacher(token, username, nickName, password) {
  return request({
    url: '/campusai/admin/teachers',
    method: 'post',
    token,
    data: { username, nickName, password },
    timeoutMs,
  })
}

export function resetUserPassword(token, userId, newPassword) {
  return request({
    url: `/campusai/admin/users/${encodeURIComponent(userId)}/password`,
    method: 'put',
    token,
    data: { newPassword },
    timeoutMs,
  })
}
