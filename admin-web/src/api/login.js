// Auth API wrappers adapted from RuoYi-Vue3. See LICENSE-RuoYi-Vue3.
import request from './request.js'

export function login(username, password, code, uuid) {
  const data = { username, password, code, uuid }
  return request({
    url: '/login',
    method: 'post',
    data,
    timeoutMs: 60000,
  })
}

export function getInfo(token) {
  return request({
    url: '/getInfo',
    method: 'get',
    token,
    timeoutMs: 60000,
  })
}

export function logout(token) {
  return request({
    url: '/logout',
    method: 'post',
    token,
  })
}

export function getCodeImg() {
  return request({ url: '/captchaImage', method: 'get', timeoutMs: 60000 })
}

export function updateProfile(token, nickName) {
  return request({ url: '/campusai/profile', method: 'put', token, data: { nickName } })
}
