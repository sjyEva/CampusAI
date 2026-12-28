<template>
  <view class="study-drawer">
    <view class="shade" @tap="close" />
    <scroll-view scroll-y class="drawer" :style="{ paddingTop: status + 'px' }">
      <view class="drawer-content">
        <view class="drawer-title" :class="{ 'is-home': current === 'home' }">
          <button v-if="current !== 'home'" class="study-text-btn study-back drawer-back" :disabled="savingPassword"
            :aria-label="current === 'password' ? '返回编辑个人信息' : '返回个人中心'" @tap="back">
            <view class="study-back-icon" />
          </button>
          <view v-if="current === 'home'" class="study-heading">
            <text>{{ labels[current] }}</text>
            <text class="drawer-title-caption">Personal Center</text>
          </view>
          <text v-else class="study-heading">{{ labels[current] }}</text>
        </view>
        <template v-if="current === 'home'">
          <view class="identity">
            <view class="photo">
              <image v-if="workspace.profile.avatar" class="photo-image" :src="workspace.profile.avatar" mode="aspectFill" />
              <text v-else>{{ initial }}</text>
            </view>
            <view class="identity-copy">
              <view class="study-subtitle">{{ workspace.profile.nickname }}</view>
            </view>
            <button class="study-text-btn account-exit" :disabled="leaving" @tap="exitAccount">{{ leaving ? '正在退出' : '退出账号' }}</button>
          </view>
          <button v-for="id in menu" :key="id" class="menu-row" @tap="openView(id)">
            <text>{{ labels[id] }}</text><view class="study-arrow" />
          </button>
        </template>
        <template v-else-if="current === 'profile'">
          <view class="study-stack">
            <view>昵称</view>
            <input v-model="nickname" class="study-field" maxlength="20" placeholder="填写昵称"
              :disabled="loadingProfile || savingProfile" />
            <view class="study-actions">
              <view class="photo" v-if="avatar"><image class="photo-image" :src="avatar" mode="aspectFill" /></view>
              <button class="study-btn" @tap="selectAvatar">更换头像</button>
            </view>
            <button class="study-btn is-primary" :loading="loadingProfile || savingProfile" :disabled="loadingProfile || savingProfile"
              @tap="saveIdentity">保存修改</button>
          </view>
          <view class="profile-account">
            <button class="menu-row" :disabled="savingProfile" @tap="openView('password')">
              <text>修改密码</text><view class="study-arrow" />
            </button>
          </view>
        </template>
        <template v-else-if="current === 'password'">
          <view class="study-stack">
            <view v-if="session.mode === 'demo'" class="study-note">模拟接口。初始演示密码为 {{ initialDemoPassword }}，退出演示或重启后恢复。</view>
            <view v-else class="study-note">新密码至少 8 个字符，UTF-8 编码后最多 72 字节。修改后所有设备都需要重新登录。</view>
            <PasswordField v-model="passwords.oldPassword" :disabled="savingPassword" :maxlength="passwordLimit" label="当前密码" placeholder="当前密码" />
            <PasswordField v-model="passwords.newPassword" :disabled="savingPassword" :maxlength="passwordLimit" label="新密码"
              :placeholder="session.mode === 'demo' ? '新密码（8 至 64 字符）' : '新密码'" />
            <PasswordField v-model="passwords.confirmPassword" :disabled="savingPassword" :maxlength="passwordLimit" label="确认新密码"
              placeholder="再次输入新密码" @confirm="savePassword" />
            <view v-if="passwordError" class="study-error" role="alert">{{ passwordError }}</view>
            <button class="study-btn is-primary" :disabled="savingPassword" :loading="savingPassword" @tap="savePassword()">保存密码</button>
          </view>
        </template>
        <template v-else-if="current === 'favorites' || current === 'library'">
          <StudyCourseFilter v-model="courseFilters[current]" :options="filterOptions" />
          <input v-model="queries[current]" class="study-field search" confirm-type="search"
            :aria-label="current === 'library' ? '搜索个人资料' : '搜索收藏'"
            :placeholder="current === 'library' ? '搜索个人资料' : '搜索收藏'" />
          <button v-if="current === 'library'" class="study-btn import" @tap="newEntry('file')">导入资料</button>
          <view v-if="current === 'favorites' && remoteFavorites.loading && !matching.length" class="study-note">正在读取课程收藏…</view>
          <view v-else-if="current === 'favorites' && remoteFavorites.error">
            <view class="study-error" role="alert">{{ remoteFavorites.error }}</view>
            <button class="study-text-btn" @tap="refreshCourseFavorites(session)">重试读取收藏</button>
          </view>
          <view v-else-if="!matching.length" class="study-note">
            {{ queries[current].trim() || courseFilters[current] !== null ? '没有匹配结果' : current === 'favorites' ? '暂无收藏' : '暂无资料或笔记' }}
          </view>
          <MaterialList v-if="matching.length" compact :items="matching" :favorites="favorites"
            :favorite-busy="remoteFavorites.loading || remoteFavorites.saving" @favorite="favorite" @preview="readEntry" />
        </template>
        <template v-else-if="current === 'guide'">
          <button v-for="item in rehearsalModules" :key="item.id" class="menu-row" @tap="rehearsal = item">
            <text>{{ item.name }}</text><view class="study-arrow" />
          </button>
        </template>
        <template v-else-if="current === 'feedback'">
          <view v-if="!workspace.feedback.length" class="study-note">暂无反馈记录</view>
          <button v-for="item in workspace.feedback" :key="item.id" class="menu-row feedback-row" @tap="viewFeedback(item)">
            <view>
              <view>{{ item.courseName }}</view>
              <view class="study-caption">{{ item.kind }} · {{ localDate(item.createdAt) }}</view>
            </view>
            <view class="study-arrow" />
          </button>
        </template>
        <template v-else-if="current === 'feedback-detail' && selectedFeedback">
          <view class="study-subtitle">{{ selectedFeedback.courseName }}</view>
          <view class="study-note">{{ selectedFeedback.kind }} · {{ localDate(selectedFeedback.createdAt) }} · 本机记录</view>
          <view class="study-text">{{ selectedFeedback.text }}</view>
        </template>
      </view>
    </scroll-view>
  </view>
  <UsageGuide v-if="rehearsal" :key="rehearsal.id" :module="rehearsal" @close="rehearsal = null" />
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
// #ifdef H5
import { onMounted, onUnmounted } from 'vue'

function dismissDrawer(event) {
  if (event.key === 'Escape' && !document.querySelector('uni-modal, .study-select-overlay')) close()
}
onMounted(() => document.addEventListener('keydown', dismissDrawer))
onUnmounted(() => document.removeEventListener('keydown', dismissDrawer))
// #endif
import MaterialList from './MaterialList.vue'
import PasswordField from './PasswordField.vue'
import StudyCourseFilter from './StudyCourseFilter.vue'
import UsageGuide from './UsageGuide.vue'
import { courseFavoriteState, refreshCourseFavorites, saveStudyFavorite, studyFavorites } from '../api/favorites.js'
import { changeStudentPassword, initialDemoPassword, signOut, syncStudentNickname } from '../api/session.js'
import { demoCourseList, studyCourses } from '../api/study.js'
import { getWorkspace, localDate, saveProfile, searchEntries } from '../api/workspace.js'
import { chooseAvatar } from '../utils/files.js'
import { courseFilterOptions, navigate, navigationMetrics, newEntry, readEntry, rehearsalModules, tell } from '../utils/study-ui.js'

const props = defineProps({
  session: { type: Object, required: true },
  workspace: { type: Object, required: true },
  courses: { type: Array, default: () => [] }
})
const emit = defineEmits(['close', 'change'])
const labels = {
  home: '个人中心', profile: '编辑个人信息', favorites: '我的收藏', library: '个人资料库',
  feedback: '过往反馈', 'feedback-detail': '反馈详情',
  password: '修改密码', connect: '连接后端', guide: '使用引导'
}
const menu = computed(() => [
  'favorites', 'library', 'feedback', 'profile',
  ...(props.session.mode === 'demo' ? ['connect'] : []), 'guide'
])
const current = ref('home')
const rehearsal = ref(null)
const nickname = ref('')
const avatar = ref('')
const loadingProfile = ref(false)
const savingProfile = ref(false)
const leaving = ref(false)
const passwords = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const savingPassword = ref(false)
const passwordLimit = computed(() => props.session.mode === 'demo' ? 64 : 140)
const passwordError = ref('')
const selectedFeedback = ref(null)
const queries = reactive({ favorites: '', library: '' })
const courseFilters = reactive({ favorites: null, library: null })
const fetchedCourses = ref(null)
let fetchingSession = null
const initial = computed(() => Array.from(props.workspace.profile.nickname || '同学')[0])
const remoteFavorites = computed(() => courseFavoriteState(props.session))
const availableCourses = computed(() => {
  if (props.session.mode === 'demo') return demoCourseList(props.workspace)
  return fetchedCourses.value?.owner === props.session.owner && fetchedCourses.value.token === props.session.token
    ? fetchedCourses.value.courses : props.courses
})
const courseNames = computed(() => new Map(availableCourses.value.map(course => [String(course.id), course.name])))
const favorites = computed(() => studyFavorites(props.session, props.workspace).map(entry => {
  if (entry.origin !== 'live') return entry
  return { ...entry, courseName: courseNames.value.get(entry.courseId) || entry.courseName || '课程 ' + entry.courseId }
}))
const entries = computed(() => current.value === 'favorites' ? favorites.value : props.workspace.library)
const filterOptions = computed(() => courseFilterOptions(availableCourses.value, entries.value, courseFilters[current.value]))
const matching = computed(() => {
  const filter = courseFilters[current.value]
  const filtered = entries.value.filter(entry => filter == null || String(entry.courseId ?? '') === filter)
  return searchEntries(filtered, queries[current.value] || '')
})
const { status } = navigationMetrics()

async function openView(view) {
  if (view === 'connect') {
    connect()
    return
  }
  if (view === 'profile') {
    nickname.value = props.workspace.profile.nickname
    avatar.value = props.workspace.profile.avatar
  }
  current.value = view
  if (view === 'favorites') void refreshCourseFavorites(props.session)
  if (view === 'favorites' || view === 'library') void loadFilterCourses()
  const session = props.session
  if (view === 'profile' && session.mode === 'live' && !loadingProfile.value && !savingProfile.value) {
    loadingProfile.value = true
    try {
      nickname.value = await syncStudentNickname(session)
      emit('change', getWorkspace(session))
    } catch (error) { tell(error) }
    finally { loadingProfile.value = false }
  }
}

async function loadFilterCourses() {
  const active = props.session
  if (active.mode !== 'live' || fetchingSession === active || fetchedCourses.value?.token === active.token) return
  fetchingSession = active
  try {
    const courses = await studyCourses(active)
    if (props.session.token === active.token) fetchedCourses.value = { owner: active.owner, token: active.token, courses }
  }
  catch { /* Entries and the current course continue to provide filter options. */ }
  finally { if (fetchingSession === active) fetchingSession = null }
}

function close() {
  if (leaving.value || savingPassword.value) return
  clearPasswords()
  emit('close')
}

function clearPasswords() {
  Object.assign(passwords, { oldPassword: '', newPassword: '', confirmPassword: '' })
  passwordError.value = ''
}

function back() {
  if (savingPassword.value) return
  if (current.value === 'password') {
    clearPasswords()
    current.value = 'profile'
  } else current.value = current.value === 'feedback-detail' ? 'feedback' : 'home'
}

async function savePassword(confirmPassword = passwords.confirmPassword) {
  if (savingPassword.value || current.value !== 'password') return
  savingPassword.value = true
  passwordError.value = ''
  const session = props.session
  try {
    await changeStudentPassword(session, { ...passwords, confirmPassword })
    clearPasswords()
    if (session.mode === 'demo') {
      current.value = 'profile'
      tell('演示密码已修改')
    } else {
      emit('close')
      uni.reLaunch({ url: '/pages/login/index?passwordChanged=1', fail: () => tell('密码已修改，请重新打开登录页') })
    }
  } catch (error) {
    if (error.code === 401) clearPasswords()
    passwordError.value = error.message
  } finally { savingPassword.value = false }
}

function viewFeedback(item) {
  selectedFeedback.value = item
  current.value = 'feedback-detail'
}

async function selectAvatar() {
  try { avatar.value = await chooseAvatar() } catch (error) { tell(error) }
}

async function saveIdentity() {
  if (loadingProfile.value || savingProfile.value) return
  savingProfile.value = true
  try {
    const selectedAvatar = avatar.value
    const updatedName = props.session.mode === 'live'
      ? await syncStudentNickname(props.session, nickname.value)
      : nickname.value
    emit('change', saveProfile(props.session, { nickname: updatedName, avatar: selectedAvatar }))
    current.value = 'home'
  } catch (error) { tell(error) }
  finally { savingProfile.value = false }
}

async function favorite(entry, enabled) {
  try {
    const workspace = await saveStudyFavorite(props.session, entry, enabled)
    if (workspace) emit('change', workspace)
  } catch (error) { tell(error) }
}

function connect() {
  emit('close')
  navigate('/pages/login/index?connect=1')
}

async function exitAccount() {
  if (leaving.value) return
  leaving.value = true
  try {
    const { confirm } = await uni.showModal({
      title: '退出账号', content: '退出后将返回登录入口。', confirmText: '退出', confirmColor: '#161513'
    })
    if (!confirm) return
    await signOut()
    emit('close')
    uni.reLaunch({ url: '/pages/login/index?signedOut=1', fail: () => tell('已退出，请重新打开登录页') })
  } catch (error) { tell(error) }
  finally { leaving.value = false }
}
</script>
