<template>
  <view class="page">
    <view class="login-card">
      <view class="title">CampusAI</view>
      <view class="muted subtitle">校园 AI 课程知识助手</view>

      <template v-if="showLoginForm">
        <view v-if="reviewRoute" class="study-note">登录后返回已加入课程的智能复习。演示记录与个人记录分开保存。</view>
        <view class="field">
          <text>账号</text>
          <view class="study-field login-input">
            <input v-model="username" class="login-input-text" placeholder="请输入账号" />
          </view>
        </view>
        <view class="field">
          <text>密码</text>
          <PasswordField :key="registering ? 'register' : 'login'" v-model="password" class="login-password" placeholder="请输入密码" />
        </view>
        <view v-if="registering" class="field">
          <text>昵称</text>
          <view class="study-field login-input">
            <input v-model="nickname" class="login-input-text" maxlength="20" placeholder="请输入 1 至 20 字的昵称" />
          </view>
        </view>
        <view v-if="registering" class="field">
          <text>确认密码</text>
          <PasswordField v-model="confirmPassword" class="login-password" label="确认密码" placeholder="再次输入密码" @confirm="signUp" />
        </view>
        <view v-if="!registering && captchaEnabled" class="field">
          <text>验证码</text>
          <view class="captcha-row">
            <view class="study-field login-input">
              <input v-model="code" class="login-input-text" placeholder="请输入验证码" @confirm="signIn" />
            </view>
            <image v-if="captchaImage" :src="captchaImage" mode="aspectFit" @tap="loadCaptcha" />
          </view>
        </view>

        <view v-if="error" class="error" role="alert">{{ error }}</view>
        <view v-if="notice" class="muted" role="status">{{ notice }}</view>
        <button v-if="!registering && !captchaReady && !captchaLoading" @tap="loadCaptcha">重试连接</button>
        <button v-if="registering" class="primary" :loading="submitting" :disabled="submitting" @tap="signUp">注册</button>
        <button v-else class="primary" :loading="submitting" :disabled="submitting || !captchaReady" @tap="signIn">登录</button>
        <button class="study-text-btn demo-link" :disabled="submitting" @tap="toggleRegistration">
          {{ registering ? '返回登录' : '注册学生账号' }}
        </button>
        <button class="study-text-btn demo-link" :disabled="submitting" @tap="openDemo">返回演示</button>
      </template>
      <view v-else class="study-stack">
        <view class="study-note" role="status">已退出账号</view>
        <button class="study-btn is-primary" @tap="openDemo">重新进入演示</button>
        <button class="study-btn" @tap="openLoginForm">登录学生账号</button>
      </view>
    </view>
  </view>
</template>

<script>
import PasswordField from '../../components/PasswordField.vue'
import { getCodeImg, login, registerStudent } from '../../api/login.js'
import { getToken, setToken } from '../../utils/auth.js'
import { signOut, studentSession } from '../../api/session.js'
import { studyCourses } from '../../api/study.js'
import { reviewDestination, reviewTool } from '../../utils/review-route.js'

export default {
  components: { PasswordField },
  data() {
    return {
      showLoginForm: true,
      reviewRoute: null,
      registering: false,
      username: '',
      password: '',
      confirmPassword: '',
      nickname: '',
      code: '',
      uuid: '',
      captchaImage: '',
      captchaEnabled: false,
      captchaReady: false,
      captchaLoading: false,
      submitting: false,
      error: '',
      notice: ''
    }
  },
  onLoad(options) {
    if (/^[1-9]\d*$/.test(options?.reviewCourse || '')) {
      this.reviewRoute = { reviewCourse: options.reviewCourse, tool: reviewTool(options) }
    }
    if (getToken()) {
      void this.afterLogin()
      return
    }
    this.showLoginForm = options?.signedOut !== '1'
    if (options?.expired === '1') this.notice = '登录状态已过期，请重新登录。'
    if (options?.passwordChanged === '1') this.notice = '密码已修改，请用新密码登录。'
    if (this.showLoginForm) this.loadCaptcha()
  },
  methods: {
    async afterLogin() {
      const token = getToken()
      let courses = []
      if (this.reviewRoute) {
        try {
          courses = await studyCourses(await studentSession())
        } catch {
          // The course list already has its own retry and login handling.
        }
      }
      if (token && token === getToken()) uni.reLaunch({ url: reviewDestination(this.reviewRoute, courses) })
    },
    openDemo() {
      const pages = getCurrentPages()
      if (this.reviewRoute && pages[pages.length - 2]?.route === 'pages/courses/detail') {
        uni.navigateBack({ delta: 1 })
        return
      }
      uni.reLaunch({ url: '/pages/courses/index' })
    },
    openLoginForm() {
      this.showLoginForm = true
      this.loadCaptcha()
    },
    toggleRegistration() {
      this.registering = !this.registering
      this.password = ''
      this.confirmPassword = ''
      this.error = ''
      this.notice = ''
      if (!this.registering && !this.captchaReady) this.loadCaptcha()
    },
    async signUp() {
      if (this.submitting) return
      if (this.password !== this.confirmPassword) {
        this.error = '两次输入的密码不一致'
        return
      }
      this.error = ''
      this.submitting = true
      try {
        await registerStudent({
          username: this.username.trim(), password: this.password, nickName: this.nickname.trim()
        })
        this.toggleRegistration()
        this.nickname = ''
        this.notice = '注册成功，请登录'
      } catch (error) {
        this.error = error.message
      } finally {
        this.submitting = false
      }
    },
    async loadCaptcha(keepError = false) {
      if (this.captchaLoading) return
      this.captchaLoading = true
      this.captchaReady = false
      if (keepError !== true) this.error = ''

      try {
        const result = await getCodeImg()
        this.captchaEnabled = result.captchaEnabled !== false
        this.code = ''
        this.uuid = result.uuid || ''
        this.captchaImage = result.img ? `data:image/gif;base64,${result.img}` : ''
        this.captchaReady = true
      } catch (error) {
        this.error = error.message
      } finally {
        this.captchaLoading = false
      }
    },
    async signIn() {
      if (this.submitting || !this.captchaReady) return
      const username = this.username.trim()
      if (!username || !this.password) {
        this.error = '请输入账号和密码'
        return
      }
      if (this.captchaEnabled && !this.code.trim()) {
        this.error = '请输入验证码'
        return
      }

      const credentials = { username, password: this.password }
      if (this.captchaEnabled) {
        credentials.code = this.code.trim()
        credentials.uuid = this.uuid
      }

      this.error = ''
      this.notice = ''
      this.submitting = true
      try {
        const result = await login(credentials)
        if (typeof result.token !== 'string' || !result.token) throw new Error('登录响应缺少凭证')
        setToken(result.token)
        try { await studentSession() } catch (error) {
          await signOut()
          throw error
        }
        await this.afterLogin()
      } catch (error) {
        this.error = error.message
        if (this.captchaEnabled) await this.loadCaptcha(true)
      } finally {
        this.submitting = false
      }
    }
  }
}
</script>

<style scoped>
.login-card {
  background: var(--campus-surface);
  border: 1px solid var(--campus-line);
  border-radius: 20rpx;
  margin-top: 64rpx;
  padding: 36rpx;
}

.subtitle {
  margin: 12rpx 0 40rpx;
}

.demo-link { display: flex; margin: 12rpx auto 0; font-size: 13px; }

.field {
  margin: 28rpx 0;
}

.login-password { margin-top: 10rpx; }

.field .login-input.study-field {
  display: flex;
  align-items: center;
  height: 84rpx;
  margin-top: 10rpx;
  padding: 0 12px !important;
}

.login-input .login-input-text {
  flex: 1;
  width: 0;
  min-width: 0;
  height: 22px;
  margin: 0;
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
}

.captcha-row {
  align-items: center;
  display: flex;
  gap: 14rpx;
}

.captcha-row .login-input {
  flex: 1;
  width: 0;
  min-width: 0;
}

.captcha-row image {
  width: 185rpx;
  height: 84rpx;
  margin-top: 10rpx;
}
</style>
