<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { listAdminUsers, updateAdminUser } from '../api/accounts.js'
import CredentialDialog from '../components/CredentialDialog.vue'
import PageHead from '../components/PageHead.vue'
import { getToken, profile, saveNickname } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { canManageAccount } from '../utils/credentials.js'
import { toast } from '../utils/toast.js'

const router = useRouter()
const rows = ref([])
const listError = ref('')
const listing = ref(false)
const q = ref('')
const role = ref('')
const enabled = ref('')
const page = ref(1)
const pageSize = 20
const total = ref(0)
const pageCount = ref(1)
const editingName = ref(false)
const savingName = ref(false)
const nickName = ref('')
const editingUser = ref(null)
const draftRole = ref('student')
const draftEnabled = ref(true)
const savingUser = ref(false)
const credentials = ref(null)
const roleText = { admin: '系统管理员', teacher: '教师', student: '学生' }
let listRequest
onBeforeUnmount(() => {
  listRequest?.abort()
  listRequest = undefined
})

onMounted(refresh)

watch([role, enabled], search)

function changePage(next) {
  page.value = next
  refresh()
}

function search() {
  page.value = 1
  refresh()
}

function enabledQuery() {
  if (enabled.value === 'true') return true
  if (enabled.value === 'false') return false
  return undefined
}

async function refresh() {
  const token = getToken()
  if (!token) return
  listRequest?.abort()
  const request = new AbortController()
  listRequest = request
  listing.value = true
  listError.value = ''
  try {
    const result = await listAdminUsers(token, {
      q: q.value.trim(),
      role: role.value || undefined,
      enabled: enabledQuery(),
      page: page.value,
      pageSize,
    }, request.signal)
    if (listRequest !== request || token !== getToken()) return
    const data = result.data || {}
    rows.value = Array.isArray(data.items) ? data.items : []
    total.value = Number(data.total) || 0
    pageCount.value = Math.max(1, Math.ceil(total.value / pageSize))
  } catch (error) {
    if (listRequest !== request || token !== getToken()) return
    if (error.name === 'AbortError') return
    if (await redirectIfUnauthorized(error, router, token)) return
    rows.value = []
    total.value = 0
    listError.value = error.message || '账号列表加载失败'
  } finally {
    if (listRequest === request) {
      listRequest = undefined
      listing.value = false
    }
  }
}

function showCreatedTeacher(username) {
  q.value = username
  // Changing either filter already triggers one search through the watcher.
  if (role.value || enabled.value) {
    role.value = ''
    enabled.value = ''
  } else {
    search()
  }
}

function openNickname() {
  nickName.value = profile.value?.nickName || ''
  editingName.value = true
}

async function saveName() {
  const name = nickName.value.trim()
  if (name.length < 1 || name.length > 20) {
    toast('昵称需要 1 至 20 字')
    return
  }
  savingName.value = true
  try {
    await saveNickname(name)
    editingName.value = false
    toast('昵称已保存')
  } catch (error) {
    if (await redirectIfUnauthorized(error, router, getToken())) return
    toast(error.message || '昵称保存失败')
  } finally {
    savingName.value = false
  }
}

function openUser(row) {
  editingUser.value = row
  draftRole.value = row.role
  draftEnabled.value = row.enabled
}

async function saveUser() {
  const row = editingUser.value
  if (!row) return
  const patch = {}
  if (draftRole.value !== row.role) patch.role = draftRole.value
  if (draftEnabled.value !== row.enabled) patch.enabled = draftEnabled.value
  if (Object.keys(patch).length === 0) {
    editingUser.value = null
    return
  }
  const token = getToken()
  savingUser.value = true
  try {
    await updateAdminUser(token, row.userId, patch)
    editingUser.value = null
    toast(patch.enabled === false || patch.role ? '已更新。对方原登录会失效，需要重新登录。' : '账号已更新')
    await refresh()
  } catch (error) {
    if (await redirectIfUnauthorized(error, router, token)) return
    toast(error.message || '账号更新失败')
  } finally {
    savingUser.value = false
  }
}
</script>

<template>
  <div class="desk-page">
    <PageHead title="用户与角色" en="Accounts" description="创建教师账号，维护用户角色、密码和启用状态。">
      <el-input v-model="q" class="tool-search" placeholder="用户名或昵称" clearable @keyup.enter="search" />
      <el-select v-model="role" class="tool-status" placeholder="全部角色">
        <el-option label="全部角色" value="" />
        <el-option label="学生" value="student" />
        <el-option label="教师" value="teacher" />
        <el-option label="系统管理员" value="admin" />
      </el-select>
      <el-select v-model="enabled" class="tool-status">
        <el-option label="全部状态" value="" />
        <el-option label="启用" value="true" />
        <el-option label="停用" value="false" />
      </el-select>
      <el-button class="btn-ghost" @click="search">查询</el-button>
      <el-button class="btn-ghost" @click="openNickname">修改昵称</el-button>
      <el-button v-if="profile?.role === 'admin'" type="primary" @click="credentials = { mode: 'create' }">
        创建教师账号
      </el-button>
    </PageHead>
    <div class="meta">
      <span>当前登录 <b>{{ profile?.nickName }}</b></span>
      <span>账号 <b>{{ profile?.userName }}</b></span>
      <span>角色 <b>{{ roleText[profile?.role] || profile?.role }}</b></span>
    </div>
    <p v-if="listing" class="foot">正在读取账号…</p>
    <div v-else-if="listError" class="foot">
      <p class="error" role="alert">{{ listError }}</p>
      <el-button class="btn-ghost" @click="refresh">重新加载</el-button>
    </div>
    <div class="sheet">
      <table class="data accounts">
        <thead>
          <tr><th>昵称</th><th>账号</th><th>角色</th><th>状态</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-if="!listing && !listError && rows.length === 0"><td colspan="5">没有符合条件的账号。</td></tr>
          <tr v-for="row in rows" :key="row.userId">
            <td :title="row.nickName">{{ row.nickName }}</td>
            <td :title="row.userName">{{ row.userName }}</td>
            <td>{{ roleText[row.role] || row.role }}</td>
            <td :class="row.enabled ? 'st-ok' : 'st'">{{ row.enabled ? '启用' : '停用' }}</td>
            <td class="row-actions">
              <template v-if="canManageAccount(profile, row)">
                <button class="link" type="button" @click="openUser(row)">调整</button>
                <button class="link" type="button" @click="credentials = { mode: 'reset', target: row }">重置密码</button>
              </template>
              <span v-else class="st">不可改</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="pageCount > 1" class="pager">
      <button class="text-btn" type="button" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
      <span>第 {{ page }} / {{ pageCount }} 页，共 {{ total }} 条</span>
      <button class="text-btn" type="button" :disabled="page >= pageCount" @click="changePage(page + 1)">下一页</button>
    </div>
    <p class="foot">预置账号和当前账号不能在列表中调整或重置密码。修改自己的密码请使用侧栏入口。停用教师或变更其角色前，请先改派该教师负责的课程。</p>

    <CredentialDialog v-if="credentials" :mode="credentials.mode" :target="credentials.target"
      @created="showCreatedTeacher" @close="credentials = null" />

    <el-dialog v-model="editingName" title="修改昵称" width="480px" class="glass-dialog" align-center>
      <p class="dialog-note">只改当前登录账号的显示名，1 至 20 字。角色和启用状态不能在这里改。</p>
      <div class="field"><label>昵称</label><el-input v-model="nickName" maxlength="20" /></div>
      <template #footer>
        <el-button class="btn-ghost" @click="editingName = false">取消</el-button>
        <el-button type="primary" :disabled="savingName" @click="saveName">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog :model-value="Boolean(editingUser)" title="调整账号" width="480px" class="glass-dialog" align-center @close="editingUser = null">
      <p class="dialog-note">{{ editingUser?.nickName }}（{{ editingUser?.userName }}）。角色或启用状态一旦变化，对方需要重新登录。</p>
      <div class="field">
        <label>角色</label>
        <el-select v-model="draftRole">
          <el-option label="学生" value="student" />
          <el-option label="教师" value="teacher" />
          <el-option label="系统管理员" value="admin" />
        </el-select>
      </div>
      <div class="field">
        <label>启用</label>
        <el-switch v-model="draftEnabled" />
      </div>
      <template #footer>
        <el-button class="btn-ghost" @click="editingUser = null">取消</el-button>
        <el-button type="primary" :disabled="savingUser" @click="saveUser">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
