<template>
  <view class="study-drawer">
    <view class="shade" @tap="$emit('close')" />
    <scroll-view scroll-y class="drawer" :style="{ paddingTop: status + 'px' }">
      <view class="drawer-content">
        <view class="drawer-title">
          <button v-if="current !== 'home'" class="study-text-btn drawer-back" aria-label="返回个人中心" @tap="back">‹ 返回</button>
          <text class="study-heading">{{ labels[current] }}</text>
        </view>
        <template v-if="current === 'home'">
          <view class="identity">
            <view class="photo">
              <image v-if="workspace.profile.avatar" class="photo-image" :src="workspace.profile.avatar" mode="aspectFill" />
              <text v-else>{{ initial }}</text>
            </view>
            <view class="identity-copy">
              <view class="study-subtitle">{{ workspace.profile.nickname }}</view>
              <view class="study-caption">{{ session.mode === 'live' ? '学生账号' : '演示账号' }}</view>
            </view>
          </view>
          <button v-for="id in menu" :key="id" class="menu-row" @tap="openView(id)">
            <text>{{ labels[id] }}</text><view class="study-arrow" />
          </button>
          <button v-if="session.mode === 'demo'" class="menu-row" @tap="connect">
            <text>连接后端</text><view class="study-arrow" />
          </button>
        </template>
        <template v-else-if="current === 'profile'">
          <view class="study-stack">
            <view>昵称</view>
            <input v-model="nickname" class="study-field" maxlength="20" placeholder="填写昵称" />
            <view class="study-actions">
              <view class="photo" v-if="avatar"><image class="photo-image" :src="avatar" mode="aspectFill" /></view>
              <button class="study-btn" @tap="selectAvatar">更换头像</button>
            </view>
            <button class="study-btn is-primary" @tap="saveIdentity">保存修改</button>
          </view>
          <view class="profile-account">
            <button class="menu-row" @tap="openView('password')">
              <text>修改密码</text><view class="study-arrow" />
            </button>
            <button class="menu-row account-exit" :disabled="leaving" @tap="exitAccount">退出账号</button>
          </view>
        </template>
        <template v-else-if="current === 'password'">
          <view v-if="session.mode === 'demo'" class="study-stack">
            <view class="study-note">模拟接口。初始演示密码为 {{ initialDemoPassword }}，退出演示或重启后恢复。</view>
            <input v-model="passwords.oldPassword" class="study-field" password maxlength="64" aria-label="当前密码"
              placeholder="当前密码" @blur="passwords.oldPassword = $event.detail.value" />
            <input v-model="passwords.newPassword" class="study-field" password maxlength="64" aria-label="新密码"
              placeholder="新密码（8 至 64 字符）" @blur="passwords.newPassword = $event.detail.value" />
            <input v-model="passwords.confirmPassword" class="study-field" password maxlength="64" aria-label="确认新密码"
              placeholder="再次输入新密码" @blur="passwords.confirmPassword = $event.detail.value" @confirm="savePassword($event.detail.value)" />
            <view v-if="passwordError" class="study-error" role="alert">{{ passwordError }}</view>
            <button class="study-btn is-primary" @tap="savePassword()">保存密码</button>
          </view>
          <view v-else class="study-note">真实改密接口待接入。演示模式可体验改密流程。</view>
        </template>
        <template v-else-if="current === 'join'">
          <view v-if="session.mode === 'demo'" class="study-stack">
            <view class="study-note">模拟接口。可试用 AI2026（人工智能导论）或 PM2026（软件项目管理）。</view>
            <input v-model="joinCode" class="study-field" maxlength="16" aria-label="课程加入码"
              placeholder="请输入课程加入码" confirm-type="done" @blur="joinCode = $event.detail.value" @confirm="addCourse($event.detail.value)" />
            <view v-if="joinError" class="study-error" role="alert">{{ joinError }}</view>
            <button class="study-btn is-primary" @tap="addCourse()">加入课程</button>
          </view>
          <view v-else class="study-note">真实加课接口待接入。演示模式可使用样例加入码。</view>
        </template>
        <template v-else-if="current === 'favorites' || current === 'library'">
          <input v-model="queries[current]" class="study-field search" confirm-type="search"
            :aria-label="current === 'library' ? '搜索个人资料' : '搜索收藏'"
            :placeholder="current === 'library' ? '搜索个人资料' : '搜索收藏'" />
          <button v-if="current === 'library'" class="study-btn import" @tap="newEntry('file')">导入资料</button>
          <view v-if="!matching.length" class="study-note">{{ queries[current].trim() ? '没有匹配结果' : '暂无资料或笔记' }}</view>
          <MaterialList v-else compact :items="matching" :favorites="workspace.favorites" @favorite="favorite" />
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
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import MaterialList from './MaterialList.vue'
import { changeDemoPassword, initialDemoPassword, signOut } from '../api/session.js'
import { favoriteEntries, joinDemoCourse, localDate, saveProfile, searchEntries, setFavorite } from '../api/workspace.js'
import { chooseAvatar } from '../utils/files.js'
import { navigate, navigationMetrics, newEntry, tell } from '../utils/study-ui.js'

const props = defineProps({
  session: { type: Object, required: true },
  workspace: { type: Object, required: true }
})
const emit = defineEmits(['close', 'change', 'joined'])
const labels = {
  home: '个人中心', profile: '编辑个人信息', favorites: '我的收藏', library: '个人资料库',
  feedback: '过往反馈', 'feedback-detail': '反馈详情', password: '修改密码', join: '添加课程'
}
const menu = ['profile', 'join', 'favorites', 'library', 'feedback']
const current = ref('home')
const nickname = ref('')
const avatar = ref('')
const leaving = ref(false)
const passwords = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const passwordError = ref('')
const joinCode = ref('')
const joinError = ref('')
const selectedFeedback = ref(null)
const queries = reactive({ favorites: '', library: '' })
const initial = computed(() => Array.from(props.workspace.profile.nickname || '同学')[0])
const matching = computed(() => searchEntries(
  current.value === 'favorites' ? favoriteEntries(props.workspace) : props.workspace.library,
  queries[current.value] || ''
))
const { status } = navigationMetrics()

function openView(view) {
  if (view === 'profile') {
    nickname.value = props.workspace.profile.nickname
    avatar.value = props.workspace.profile.avatar
  }
  if (view === 'join') {
    joinCode.value = ''
    joinError.value = ''
  }
  current.value = view
}

function back() {
  if (current.value === 'password') {
    Object.assign(passwords, { oldPassword: '', newPassword: '', confirmPassword: '' })
    passwordError.value = ''
    current.value = 'profile'
  } else current.value = current.value === 'feedback-detail' ? 'feedback' : 'home'
}

function savePassword(confirmPassword = passwords.confirmPassword) {
  try {
    changeDemoPassword(props.session, { ...passwords, confirmPassword })
    back()
    tell('演示密码已修改')
  } catch (error) { passwordError.value = error.message }
}

function addCourse(code = joinCode.value) {
  try {
    const { course, alreadyJoined, workspace } = joinDemoCourse(props.session, code)
    emit('change', workspace)
    emit('joined')
    emit('close')
    tell(alreadyJoined ? '你已加入「' + course.name + '」' : '已加入「' + course.name + '」')
  } catch (error) { joinError.value = error.message }
}

function viewFeedback(item) {
  selectedFeedback.value = item
  current.value = 'feedback-detail'
}

async function selectAvatar() {
  try { avatar.value = await chooseAvatar() } catch (error) { tell(error) }
}

function saveIdentity() {
  try {
    emit('change', saveProfile(props.session, { nickname: nickname.value, avatar: avatar.value }))
    current.value = 'home'
  } catch (error) { tell(error) }
}

function favorite(entry, enabled) {
  try { emit('change', setFavorite(props.session, entry, enabled)) } catch (error) { tell(error) }
}

function connect() {
  emit('close')
  navigate('/pages/login/index?connect=1')
}

async function exitAccount() {
  if (leaving.value) return
  leaving.value = true
  try {
    const { confirm } = await uni.showModal({ title: '退出账号', content: '退出后将返回登录入口。', confirmText: '退出' })
    if (!confirm) return
    await signOut()
    emit('close')
    uni.reLaunch({ url: '/pages/login/index?signedOut=1', fail: () => tell('已退出，请重新打开登录页') })
  } catch (error) { tell(error) }
  finally { leaving.value = false }
}
</script>
