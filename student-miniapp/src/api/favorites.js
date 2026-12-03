import { shallowRef } from 'vue'
import { getToken } from '../utils/auth.js'
import request from '../utils/request.js'
import { entryKey, favoriteEntries, setFavorite } from './workspace.js'

const empty = { entries: [], loading: false, saving: false, error: '' }
const server = shallowRef({ ...empty, token: null })
let pending = Promise.resolve()

export function courseFavoriteState(session) {
  return session?.token && session.token === server.value.token ? server.value : empty
}

export function studyFavorites(session, workspace) {
  return [...courseFavoriteState(session).entries, ...(workspace ? favoriteEntries(workspace) : [])]
}

function prepare(session) {
  const token = session?.token
  if (!token || getToken() !== token) throw new Error('登录状态已变化，请重新登录')
  if (server.value.token !== token) {
    server.value = { ...empty, token }
    pending = Promise.resolve()
  }
  return token
}

function update(token, patch) {
  if (server.value.token === token) server.value = { ...server.value, ...patch }
}

function queue(operation) {
  const result = pending.then(operation)
  pending = result.catch(() => {})
  return result
}

async function fetchFor(token, options) {
  if (getToken() !== token) throw new Error('登录状态已变化，请重新登录')
  const result = await request(options)
  if (getToken() !== token) throw new Error('登录状态已变化，请重新登录')
  return result
}

export async function refreshCourseFavorites(session) {
  if (session?.mode !== 'live' || getToken() !== session.token) return
  const token = prepare(session)
  if (server.value.loading) return
  update(token, { loading: true, error: '' })
  await queue(async () => {
    try {
      const { data } = await fetchFor(token, { url: '/campusai/favorites' })
      if (!Array.isArray(data)) throw new Error('收藏列表格式有误')
      const entries = data.map(item => ({
        origin: 'live', courseId: String(item.courseId), id: item.materialId, version: item.version,
        name: item.filename, filename: item.filename, category: '课程资料'
      }))
      update(token, { entries })
    } catch (error) {
      const message = error.code === 404 ? '当前后端尚未提供收藏列表' : error.message
      update(token, { entries: [], error: message })
    } finally {
      update(token, { loading: false })
    }
  })
}

export async function saveStudyFavorite(session, entry, enabled) {
  if (entry.origin !== 'live') return setFavorite(session, entry, enabled)
  const token = prepare(session)
  if (server.value.saving) return null
  update(token, { saving: true })
  await queue(async () => {
    const url = '/campusai/courses/' + encodeURIComponent(entry.courseId)
      + '/materials/' + encodeURIComponent(entry.id) + '/favorite'
    try {
      await fetchFor(token, { url, method: enabled ? 'PUT' : 'DELETE' })
      if (server.value.token !== token) return
      const key = entryKey(entry)
      const entries = server.value.entries.filter(item => entryKey(item) !== key)
      if (enabled) entries.unshift(entry)
      update(token, { entries })
    } finally {
      update(token, { saving: false })
    }
  })
  return null
}
