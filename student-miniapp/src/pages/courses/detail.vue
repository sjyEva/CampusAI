<template>
  <StudyHeader back title="课程详情" :mode="session?.mode" :profile="workspace?.profile" @profile="drawerOpen = !!workspace" />
  <view class="study-page study-detail with-assistant">
    <view v-if="loading" class="study-note">正在加载课程…</view>
    <view v-else-if="loadError" class="study-section">
      <view class="study-error">{{ loadError }}</view>
      <button v-if="courseId" class="study-btn" @tap="load">重新加载</button>
    </view>
    <template v-else-if="course && workspace">
      <view class="course-head">
        <view class="study-mark" />
        <view class="course-hero">
          <view class="study-caption code">{{ course.courseCode }}</view>
          <view class="course-title">{{ course.name }}</view>
          <view v-if="course.teacher" class="study-small">{{ course.teacher }}</view>
        </view>
      </view>
      <view class="tabs" aria-label="课程功能">
        <button v-for="item in tabs" :key="item.id" class="tab" :class="{ active: tab === item.id }" @tap="tab = item.id">{{ item.name }}</button>
      </view>
      <template v-if="tab === 'materials'">
        <view class="study-section">
          <view class="panel-title"><text class="study-heading">个人资料与笔记</text><text class="study-tag">仅本机</text></view>
          <view class="study-actions">
            <button class="study-btn" @tap="newEntry('file', course.id)">导入资料</button>
            <button class="study-btn" @tap="newEntry('note', course.id)">写笔记</button>
          </view>
          <view v-if="personal.length" class="personal-list">
            <MaterialList :items="personal" :favorites="favorites" @favorite="favorite" />
          </view>
          <view v-else class="study-note">暂无个人资料或笔记</view>
        </view>
        <view class="study-section">
          <view class="panel-title"><text class="study-heading">课程资料</text><text class="study-tag">{{ session.mode === 'live' ? '后端已发布' : '演示数据' }}</text></view>
          <view class="material-controls study-stack">
            <picker v-if="chapters.length" :range="chapterOptions" range-key="title" :value="chapterIndex"
              :disabled="chaptersPending || materialsPending" @change="selectChapter">
              <view class="study-field study-picker"><text>按章节查看</text><text>{{ chapterOptions[chapterIndex].title }} ›</text></view>
            </picker>
            <view v-else-if="chaptersPending" class="study-note">正在读取章节…</view>
            <view v-else-if="chaptersError">
              <view class="study-error">{{ chaptersError }}</view>
              <button class="study-text-btn" @tap="loadChapters">重试读取章节</button>
            </view>
            <view v-else class="study-note">暂无章节，以下显示全部资料。</view>
          </view>
          <view v-if="chaptersPending || materialsPending" class="study-note">正在读取资料…</view>
          <view v-else-if="materialsError">
            <view class="study-error">{{ materialsError }}</view>
            <button class="study-btn" @tap="loadMaterials">重新加载资料</button>
          </view>
          <MaterialList v-else-if="materials.length" :items="materials" :favorites="favorites"
            :favorite-busy="favoriteState.loading || favoriteState.saving" @favorite="favorite" />
          <view v-else class="study-note">{{ chapterIndex ? '本章节暂无已发布资料' : '暂无已发布资料' }}</view>
        </view>
        <view v-if="session.mode === 'live'" class="study-section study-stack">
          <view class="study-heading">搜索课程原文</view>
          <view class="material-search">
            <input v-model="keyword" class="study-field search" confirm-type="search" maxlength="500"
              placeholder="输入知识点或关键词" aria-label="搜索课程原文" :disabled="searchPending" @confirm="searchMaterials" />
            <button class="study-btn" :disabled="searchPending || !keyword.trim()" @tap="searchMaterials">搜索</button>
          </view>
          <view v-if="searchPending" class="study-note">正在检索…</view>
          <template v-else-if="submittedQuery && submittedQuery === keyword.trim()">
            <view v-if="searchError" class="study-error">{{ searchError }}</view>
            <template v-else-if="searchResults.length">
              <view v-for="source in searchResults" :key="source.chunkId" class="search-hit study-stack">
                <view class="study-subtitle">{{ source.filename }}</view>
                <view class="study-caption">{{ sourceLocation(source) }}</view>
                <view class="study-text">{{ source.text }}</view>
                <button class="study-text-btn" @tap="openSearchSource(source)">查看原文 ›</button>
              </view>
            </template>
            <view v-else class="study-note">未找到相关原文，可以换个关键词。</view>
          </template>
        </view>
        <view class="study-section">
          <view class="panel-title"><text class="study-heading">课程简介</text></view>
          <view class="study-text">{{ course.description || '暂无课程简介' }}</view>
        </view>
      </template>
      <view v-else class="study-section study-stack">
        <view class="panel-title"><text class="study-heading">教师反馈</text><text class="study-tag">本机演示</text></view>
        <view class="study-caption">反馈保存于本机，可在个人中心查看。</view>
        <picker :range="feedbackKinds" :value="kindIndex" @change="kindIndex = Number($event.detail.value)">
          <view class="study-field study-picker"><text>反馈分类</text><text>{{ feedbackKinds[kindIndex] }} ›</text></view>
        </picker>
        <textarea v-model="feedback" class="study-field study-textarea" maxlength="500" aria-label="反馈内容" placeholder="描述你的问题或建议" />
        <view v-if="feedbackError" class="study-error">{{ feedbackError }}</view>
        <button class="study-btn is-primary submit" @tap="sendFeedback">提交反馈</button>
        <view v-for="item in feedbackRows" :key="item.id" class="feedback-row">
          <view class="study-caption">{{ item.kind }} · {{ localDate(item.createdAt) }}</view>
          <view class="study-text">{{ item.text }}</view>
        </view>
      </view>
    </template>
  </view>
  <CourseAssistant v-if="course && session && !loadError" :session="session" :course="course"
    :start-open="startOpen" :source-epoch="contentEpoch" />
  <StudentDrawer v-if="drawerOpen && workspace && session" :workspace="workspace" :session="session" :courses="course ? [course] : []"
    @close="drawerOpen = false" @change="workspace = $event" />
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue'
import { onHide, onLoad, onShow } from '@dcloudio/uni-app'
import StudyHeader from '../../components/StudyHeader.vue'
import StudentDrawer from '../../components/StudentDrawer.vue'
import CourseAssistant from '../../components/CourseAssistant.vue'
import MaterialList from '../../components/MaterialList.vue'
import { courseFavoriteState, refreshCourseFavorites, saveStudyFavorite, studyFavorites } from '../../api/favorites.js'
import { studentSession } from '../../api/session.js'
import { searchCourseMaterials, sourceLocation, studyChapters, studyCourse, studyMaterials } from '../../api/study.js'
import { feedbackKinds, getWorkspace, localDate, submitFeedback } from '../../api/workspace.js'
import { newEntry, readEntry, tell } from '../../utils/study-ui.js'

const tabs = [{ id: 'materials', name: '课程资料' }, { id: 'feedback', name: '教师反馈' }]
const courseId = ref('')
const course = ref(null)
const session = shallowRef(null)
const workspace = ref(null)
const tab = ref('materials')
const loading = ref(false)
const loadError = ref('')
const chapters = ref([])
const chapterIndex = ref(0)
const chaptersPending = ref(false)
const chaptersError = ref('')
const materials = ref([])
const materialsPending = ref(false)
const materialsError = ref('')
const keyword = ref('')
const submittedQuery = ref('')
const searchResults = ref([])
const searchPending = ref(false)
const searchError = ref('')
const contentEpoch = ref(0)
let refreshOnShow = false
const drawerOpen = ref(false)
const startOpen = ref(false)
const kindIndex = ref(0)
const feedback = ref('')
const feedbackError = ref('')
const chapterOptions = computed(() => [{ id: null, title: '全部章节' }, ...chapters.value])
const personal = computed(() => workspace.value?.library.filter(item => item.courseId === courseId.value) || [])
const feedbackRows = computed(() => workspace.value?.feedback.filter(item => item.courseId === courseId.value).slice(0, 4) || [])
const favoriteState = computed(() => courseFavoriteState(session.value))
const favorites = computed(() => studyFavorites(session.value, workspace.value))

onLoad(options => {
  if (!/^[1-9]\d*$/.test(options?.id || '')) {
    loadError.value = '课程编号无效'
    return
  }
  courseId.value = options.id
  startOpen.value = options.ask === '1'
  load()
})

onHide(() => {
  refreshOnShow = true
  if (session.value?.mode === 'live') contentEpoch.value++
})

onShow(async () => {
  if (!session.value) return
  workspace.value = getWorkspace(session.value)
  void refreshCourseFavorites(session.value)
  if (!refreshOnShow || session.value.mode !== 'live' || !course.value) return
  refreshOnShow = false

  const epoch = ++contentEpoch.value
  materials.value = []
  materialsPending.value = false
  chaptersPending.value = false
  submittedQuery.value = ''
  searchResults.value = []
  searchError.value = ''
  searchPending.value = false
  await loadChapters()
  if (epoch === contentEpoch.value) await loadMaterials()
})

async function load() {
  if (loading.value) return
  loadError.value = ''
  loading.value = true
  try {
    session.value = await studentSession()
    workspace.value = getWorkspace(session.value)
    course.value = await studyCourse(session.value, courseId.value)
    void refreshCourseFavorites(session.value)
    loadChapters()
    loadMaterials()
  } catch (error) {
    loadError.value = error.message
  } finally {
    loading.value = false
  }
}

async function loadChapters() {
  if (chaptersPending.value) return
  chaptersPending.value = true
  chaptersError.value = ''
  const epoch = contentEpoch.value
  const selectedId = chapterOptions.value[chapterIndex.value]?.id
  try {
    const updated = await studyChapters(session.value, course.value)
    if (epoch !== contentEpoch.value) return
    chapters.value = updated
    chapterIndex.value = Math.max(0, chapterOptions.value.findIndex(chapter => chapter.id === selectedId))
  } catch (error) {
    if (epoch === contentEpoch.value) chaptersError.value = error.message
  } finally {
    if (epoch === contentEpoch.value) chaptersPending.value = false
  }
}

function selectChapter(event) {
  const index = Number(event.detail.value)
  if (materialsPending.value || !chapterOptions.value[index] || index === chapterIndex.value) return
  chapterIndex.value = index
  loadMaterials()
}

async function loadMaterials() {
  if (materialsPending.value) return
  materialsPending.value = true
  materialsError.value = ''
  const epoch = contentEpoch.value
  const chapterId = chapterOptions.value[chapterIndex.value].id
  try {
    const updated = await studyMaterials(session.value, course.value, chapterId)
    if (epoch === contentEpoch.value) materials.value = updated
  } catch (error) {
    if (epoch === contentEpoch.value) materialsError.value = error.message
  } finally {
    if (epoch === contentEpoch.value) materialsPending.value = false
  }
}

async function searchMaterials() {
  const query = keyword.value.trim()
  if (!query || searchPending.value) return
  submittedQuery.value = query
  searchPending.value = true
  searchResults.value = []
  searchError.value = ''
  const epoch = contentEpoch.value
  try {
    const result = await searchCourseMaterials(course.value, query)
    if (epoch !== contentEpoch.value) return
    searchResults.value = result.sources
    if (result.status === 'sources_changed') searchError.value = '资料状态已变化，请重新搜索。'
  } catch (error) {
    if (epoch === contentEpoch.value) searchError.value = error.message
  } finally {
    if (epoch === contentEpoch.value) searchPending.value = false
  }
}

function openSearchSource(source) {
  readEntry({ origin: 'live', id: source.materialId, courseId: course.value.id, version: source.version }, source.chunkId)
}

async function favorite(entry, enabled) {
  try {
    const snapshot = await saveStudyFavorite(session.value, entry, enabled)
    if (snapshot) workspace.value = snapshot
  } catch (error) { tell(error) }
}

function sendFeedback() {
  feedbackError.value = ''
  try {
    workspace.value = submitFeedback(session.value, course.value, feedbackKinds[kindIndex.value], feedback.value)
    feedback.value = ''
    tell('已保存本机反馈')
  } catch (error) { feedbackError.value = error.message }
}
</script>
