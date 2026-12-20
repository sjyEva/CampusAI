<template>
  <StudyHeader id="home-study-header" title="CampusAI" :mode="session?.mode" :profile="workspace?.profile" @profile="openProfile" />
  <view class="study-page study-home">
    <view v-if="loadError" class="study-section">
      <view class="study-error">{{ loadError }}</view>
      <view class="study-actions">
        <button class="study-btn" @tap="load(true)">重新加载</button>
        <button v-if="getToken()" class="study-btn" @tap="backToDemo">返回演示</button>
      </view>
    </view>
    <view v-if="workspace" class="study-section fold home-todos">
      <view class="home-section-header">
        <view class="fold-heading">
          <view class="fold-title">
            <view class="study-heading section-title todo-heading">
              <text class="home-title-label">待办清单</text>
              <text class="home-title-caption">TO DO LIST</text>
            </view>
            <button class="study-text-btn todo-archive-toggle" :aria-expanded="completedOpen" @tap="toggleCompleted">
              <text>已完成 {{ completedTodos.length }} / {{ todos.length }}</text>
              <view class="fold-chevron" :class="{ 'is-open': completedOpen }" />
            </button>
            <view v-if="!todoCollapsed && todos.length" class="todo-progress" aria-hidden="true">
              <view class="progress-fill" :style="{ width: progress + '%' }" />
            </view>
          </view>
          <button class="study-text-btn fold-toggle" :aria-expanded="!todoCollapsed"
            :aria-label="todoCollapsed ? '展开待办清单' : '收起待办清单'" @tap="toggleTodoSection">
            <view class="fold-chevron" :class="{ 'is-open': !todoCollapsed }" />
          </button>
        </view>
        <view class="section-guide-copy">记录学习任务，完成后打勾。</view>
      </view>
      <view v-if="completedOpen" class="todo-archive">
        <view v-if="!completedTodos.length" class="study-note">暂无已完成事项</view>
        <view v-for="item in completedTodos" :key="item.id" class="todo-row">
          <checkbox-group class="todo-content" @change="toggleTodo(item, $event)">
            <label class="todo-label">
              <checkbox class="todo-check" :value="item.id" checked color="#665335" />
              <text class="todo-text completed">{{ item.text }}</text>
            </label>
          </checkbox-group>
          <button class="study-text-btn todo-edit" :aria-label="'编辑 ' + item.text" @tap="editTodo(item)">编辑</button>
        </view>
      </view>
      <template v-if="!todoCollapsed">
        <view v-if="!activeTodos.length" class="study-note">暂无待办事项</view>
        <view v-for="(item, index) in activeTodos" :key="item.id" class="todo-row">
          <checkbox-group class="todo-content" @change="toggleTodo(item, $event)">
            <label class="todo-label">
              <checkbox class="todo-check" :value="item.id" :checked="item.done" color="#665335" />
              <text class="todo-text" :class="{ completed: item.done }">{{ item.text }}</text>
            </label>
          </checkbox-group>
          <view class="todo-actions">
            <button class="study-text-btn todo-move" :disabled="index === 0" :aria-label="'上移 ' + item.text" @tap="update(moveTodo, item.id, -1)">↑</button>
            <button class="study-text-btn todo-move" :disabled="index === activeTodos.length - 1" :aria-label="'下移 ' + item.text" @tap="update(moveTodo, item.id, 1)">↓</button>
            <button class="study-text-btn todo-edit" :aria-label="'编辑 ' + item.text" @tap="editTodo(item)">编辑</button>
          </view>
        </view>
        <view class="add-todo">
          <input v-model="draft" class="study-field todo-input" maxlength="64" placeholder="添加一项待办" aria-label="新待办" @confirm="addTodo" />
          <button class="study-btn todo-add-button" @tap="addTodo">添加</button>
        </view>
      </template>
    </view>
    <view v-if="workspace" class="study-section fold home-catalog">
      <view class="home-section-header catalog-header">
        <view class="fold-heading">
          <view class="fold-title">
            <view class="study-heading section-title catalog-heading">
              <text>课程列表</text>
              <text class="home-title-caption">COURSE LIST</text>
            </view>
            <text class="study-small fold-count">{{ matchedCourses.length }} 门</text>
          </view>
          <view class="catalog-controls">
            <button id="quick-add-course" class="study-btn catalog-icon course-add" aria-label="添加课程" @tap="openJoin">
              <view class="catalog-icon-face"><view class="catalog-glyph plus-glyph" /></view>
            </button>
            <button class="study-btn catalog-icon course-search-toggle" :aria-expanded="searchOpen" aria-label="搜索课程"
              :class="{ 'is-active': searchOpen }" @tap="toggleSearch">
              <view class="catalog-icon-face"><view class="catalog-glyph search-glyph" /></view>
            </button>
            <button class="study-text-btn fold-toggle course-fold" :aria-expanded="!catalogCollapsed"
              :aria-label="catalogCollapsed ? '展开课程列表' : '收起课程列表'" @tap="toggleCatalog">
              <view class="fold-chevron" :class="{ 'is-open': !catalogCollapsed }" />
            </button>
          </view>
        </view>
        <view class="section-guide-copy">查找已加入的课程，进入后查看资料与练习。</view>
      </view>
      <template v-if="!catalogCollapsed">
        <view v-if="searchOpen && !quickStart" class="catalog-tools">
          <input v-model="query" class="study-field search" :focus="searchOpen" confirm-type="search" aria-label="课程搜索词" placeholder="输入课程名或编号" />
        </view>
        <view v-if="loading && !matchedCourses.length" class="study-note">正在加载课程…</view>
        <view v-else-if="!matchedCourses.length && !loadError" class="study-note">{{ query.trim() ? '没有匹配的课程' : '暂无已选课程' }}</view>
        <button v-for="(course, index) in matchedCourses" :key="course.id" :id="index === 0 ? 'quick-first-course' : undefined" class="course-row course-entry"
          :aria-label="'进入 ' + course.name" @tap="openCourse(course.id)">
            <view class="study-mark" />
            <view class="course-copy">
              <view class="study-subtitle">{{ course.name }}</view>
              <view class="study-caption code">{{ course.courseCode }}{{ course.teacher ? ' · ' + course.teacher : '' }}</view>
            </view>
            <view class="study-arrow" />
        </button>
      </template>
    </view>
  </view>
  <StudentDrawer v-if="drawerOpen && workspace && session" :key="session.owner" :workspace="workspace" :session="session"
    :courses="courses" @close="drawerOpen = false" @change="workspace = $event" />
  <CourseJoin v-if="joinOpen && session" :key="session.owner" :session="session"
    @close="joinOpen = false" @joined="refreshAfterJoin" @connect="connectStudent" />
  <GuideSpotlight v-if="quickStart && guideHomeStep" :target="profileGuideTarget"
    :step="guideHomeStep" :total="guideHomeStep" hint="头像 → 个人中心 → 使用引导"
    continue-label="完成" exit-label="" @continue="finishQuickStart" />
  <GuideSpotlight v-else-if="quickStart" :target="matchedCourses.length ? '#quick-first-course' : '#quick-add-course'"
    :step="1" :total="matchedCourses.length ? 3 : 2" scroll-page
    :hint="matchedCourses.length ? '点开一门课程。' : '点加号，输入老师给的加入码。'" @skip="finishQuickStart" />
  <view v-if="editing" class="todo-editor">
    <view class="edit-shade" @tap="editing = null" />
    <view class="edit-sheet study-stack">
      <view class="fold-heading">
        <text class="study-heading">编辑待办</text>
        <button class="study-text-btn" @tap="editing = null">关闭</button>
      </view>
      <input v-model="editText" class="study-field" maxlength="64" aria-label="待办内容" @confirm="commitEdit" />
      <view class="study-actions">
        <button class="study-btn is-primary" @tap="commitEdit">保存修改</button>
        <button class="study-text-btn remove" @tap="deleteTodo">移除待办</button>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed, ref, shallowRef, watch } from 'vue'
import { onShow, onUnload } from '@dcloudio/uni-app'
import CourseJoin from '../../components/CourseJoin.vue'
import GuideSpotlight from '../../components/GuideSpotlight.vue'
import StudyHeader from '../../components/StudyHeader.vue'
import StudentDrawer from '../../components/StudentDrawer.vue'
import { refreshCourseFavorites } from '../../api/favorites.js'
import { demoCourseList, studyCourses } from '../../api/study.js'
import { signOut, studentSession } from '../../api/session.js'
import { getWorkspace, isArchivedTodo, moveTodo, removeTodo, saveTodo, setSection, todoArchiveDelay } from '../../api/workspace.js'
import { getToken } from '../../utils/auth.js'
import { markUsageGuideSeen, navigate, needsUsageGuide, queueUsageGuideHomeStep, tell, usageGuideHomeStep } from '../../utils/study-ui.js'

const session = shallowRef(null)
const workspace = shallowRef(null)
const courses = shallowRef([])
const query = ref('')
const draft = ref('')
const loadError = ref('')
const loading = ref(false)
const drawerOpen = ref(false)
const joinOpen = ref(false)
const todoCollapsed = ref(true)
const completedOpen = ref(false)
const todoNow = ref(Date.now())
const searchOpen = ref(false)
const quickStartPending = ref(needsUsageGuide())
const guideHomeStep = ref(0)
const editing = ref(null)
const editText = ref('')
// #ifdef MP-WEIXIN
const profileGuideTarget = '#home-study-header >>> .avatar'
// #endif
// #ifndef MP-WEIXIN
const profileGuideTarget = '#home-study-header .avatar'
// #endif

let archiveTimer
let reloadRequested = false
let reloadFresh = false
const matchedCourses = computed(() => {
  const keyword = query.value.trim().toLowerCase()
  const list = session.value?.mode === 'demo' ? demoCourseList(workspace.value) : courses.value
  return list.filter(course => (course.name + ' ' + course.courseCode).toLowerCase().includes(keyword))
})
const todos = computed(() => workspace.value?.todos || [])
const activeTodos = computed(() => todos.value.filter(item => !isArchivedTodo(item, todoNow.value)))
const completedTodos = computed(() => todos.value.filter(item => isArchivedTodo(item, todoNow.value)))
const progress = computed(() => Math.round(100 * completedTodos.value.length / (todos.value.length || 1)))
const quickStart = computed(() => quickStartPending.value && !!workspace.value && !loading.value && !loadError.value &&
  !drawerOpen.value && !joinOpen.value && !editing.value && !searchOpen.value)
const catalogCollapsed = computed(() => (!quickStart.value || guideHomeStep.value > 0) && !!workspace.value?.collapsed?.courses)

watch(todos, refreshTodoArchive)
onShow(() => {
  quickStartPending.value = needsUsageGuide()
  guideHomeStep.value = usageGuideHomeStep()
  refreshTodoArchive()
  void load()
})
onUnload(() => clearTimeout(archiveTimer))

function refreshTodoArchive() {
  clearTimeout(archiveTimer)
  const now = Date.now()
  todoNow.value = now
  const deadlines = activeTodos.value.filter(item => item.done).map(item => item.completedAt + todoArchiveDelay)
  if (deadlines.length) {
    const delay = Math.min(...deadlines) - now
    archiveTimer = setTimeout(refreshTodoArchive, Math.min(delay, todoArchiveDelay))
  }
}

async function load(fresh = false) {
  if (loading.value) {
    reloadRequested = true
    reloadFresh ||= fresh
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const active = await studentSession()
    if (session.value && (session.value.owner !== active.owner || session.value.token !== active.token)) {
      query.value = ''
      draft.value = ''
      drawerOpen.value = false
      joinOpen.value = false
      editing.value = null
      todoCollapsed.value = true
      completedOpen.value = false
      searchOpen.value = false
      courses.value = []
    }
    session.value = active
    workspace.value = getWorkspace(active)
    if (drawerOpen.value) void refreshCourseFavorites(active)
    if (active.mode === 'live') {
      const updated = await studyCourses(active, { fresh })
      if (getToken() === active.token) courses.value = updated
    }
  } catch (error) {
    if ([401, 403].includes(error.code) || (session.value?.mode === 'live' && getToken() !== session.value.token)) courses.value = []
    loadError.value = error.message
  } finally {
    loading.value = false
    if (reloadRequested) {
      reloadRequested = false
      const force = reloadFresh
      reloadFresh = false
      void load(force)
    }
  }
}

function refreshAfterJoin({ course, alreadyJoined, workspace: updatedWorkspace }, active) {
  if (session.value?.owner !== active.owner || session.value?.token !== active.token) return
  if (updatedWorkspace) workspace.value = updatedWorkspace
  query.value = ''
  if (workspace.value.collapsed.courses) update(setSection, 'courses', false)
  joinOpen.value = false
  if (active.mode === 'live') {
    // The successful join already returned the course; show it while refreshing the catalogue.
    if (course && !courses.value.some(item => String(item.id) === String(course.id))) courses.value = [course, ...courses.value]
    void load(true)
  }
  tell(alreadyJoined ? '你已加入「' + course.name + '」' : '已加入「' + course.name + '」')
}

function connectStudent() {
  joinOpen.value = false
  navigate('/pages/login/index?connect=1')
}

function finishQuickStart() {
  quickStartPending.value = false
  guideHomeStep.value = 0
  markUsageGuideSeen()
}

function openProfile() {
  if (!workspace.value || (quickStart.value && !guideHomeStep.value)) return
  if (quickStart.value) finishQuickStart()
  drawerOpen.value = true
}

function openJoin() {
  if (quickStart.value) {
    queueUsageGuideHomeStep(2)
    guideHomeStep.value = usageGuideHomeStep()
  }
  joinOpen.value = true
}

function openCourse(id) {
  const url = '/pages/courses/detail?id=' + encodeURIComponent(id)
  navigate(quickStart.value ? url + '&quickStart=1' : url)
}

function toggleSearch() {
  if (quickStart.value) return
  searchOpen.value = !searchOpen.value
  if (searchOpen.value && catalogCollapsed.value) update(setSection, 'courses', false)
  if (!searchOpen.value) query.value = ''
}

function toggleCatalog() {
  if (update(setSection, 'courses', !catalogCollapsed.value) && catalogCollapsed.value) {
    searchOpen.value = false
    query.value = ''
  }
}

function toggleTodoSection() {
  if (quickStart.value) return
  todoCollapsed.value = !todoCollapsed.value
  if (todoCollapsed.value) completedOpen.value = false
}

function toggleCompleted() {
  if (!quickStart.value) completedOpen.value = !completedOpen.value
}

async function backToDemo() {
  await signOut()
  load()
}

function update(operation, ...args) {
  if (!session.value || quickStart.value) return false
  try {
    workspace.value = operation(session.value, ...args)
    return true
  } catch (error) {
    tell(error)
    return false
  }
}

function toggleTodo(item, event) {
  const done = event.detail.value.includes(item.id)
  if (update(saveTodo, { id: item.id, done }) && !done && isArchivedTodo(item, todoNow.value)) {
    todoCollapsed.value = false
  }
}

function addTodo() {
  if (update(saveTodo, { text: draft.value })) draft.value = ''
}

function editTodo(item) {
  if (quickStart.value) return
  editing.value = item
  editText.value = item.text
}

function commitEdit() {
  if (editing.value && update(saveTodo, { id: editing.value.id, text: editText.value })) editing.value = null
}

function deleteTodo() {
  if (editing.value && update(removeTodo, editing.value.id)) editing.value = null
}
</script>
