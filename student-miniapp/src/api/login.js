// Adapted from RuoYi-App api/login.js (MIT). See LICENSE-RuoYi-App.
import request from '../utils/request.js'

export function login(credentials) {
  return request({
    url: '/login',
    headers: { isToken: false },
    method: 'POST',
    data: credentials
  })
}

export function getInfo() {
  return request({ url: '/getInfo' })
}

export function registerStudent(account) {
  return request({ url: '/register', method: 'POST', headers: { isToken: false }, data: account })
}

export function getProfile() {
  return request({ url: '/campusai/profile' })
}

export function updateProfile(nickName) {
  return request({ url: '/campusai/profile', method: 'PUT', data: { nickName } })
}

export function logout() {
  return request({ url: '/logout', method: 'POST', redirectOnUnauthorized: false })
}

export function getCodeImg() {
  return request({ url: '/captchaImage', headers: { isToken: false } })
}
