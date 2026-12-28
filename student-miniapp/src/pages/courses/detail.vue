<template>
  <StudyHeader back title="课程详情" :mode="session?.mode" :show-profile="false" :before-back="backWithinCourse" />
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
      <view class="study-tabs" aria-label="课程功能">
        <button v-for="item in tabs" :key="item.id" class="study-tab" :class="{ active: tab === item.id }"
          :aria-pressed="tab === item.id" @tap="selectTab(item.id)">{{ item.name }}</button>
      </view>
      <template v-if="tab === 'materials'">
        <view class="learning-card detail-module study-stack">
          <view class="detail-main-heading">
            <text class="study-heading detail-section-title">课程资料</text>
            <text class="study-tag">{{ session.mode === 'live' ? '后端已发布' : '演示数据' }}</text>
          </view>
          <button v-if="recentReading" class="learning-item resume-reading" :aria-label="'继续阅读 ' + recentReading.name" @tap="resumeReading">
            <view class="learning-item-copy">
              <view class="study-subtitle">继续阅读</view>
              <view class="study-small resume-file">{{ recentReading.name }}</view>
              <view v-if="recentReading.location" class="study-caption">{{ recentReading.location }}</view>
            </view>
            <view class="study-arrow" />
          </button>
          <view class="material-controls study-stack">
            <StudySelect v-if="chapters.length" ref="chapterSelect" label="按章节查看" :options="chapterOptions"
              label-key="title" :value="chapterIndex" @change="selectChapter" />
            <view v-else-if="chaptersPending" class="study-note">正在读取章节…</view>
            <view v-else-if="!chaptersError" class="study-note">暂无章节，以下显示全部资料。</view>
            <view v-if="chaptersError">
              <view class="study-error">{{ chaptersError }}</view>
              <button class="study-text-btn" @tap="loadChapters()">重试读取章节</button>
            </view>
          </view>
          <view v-if="materialsPending && !materials.length" class="study-note">正在读取资料…</view>
          <view v-if="materialsError">
            <view class="study-error">{{ materialsError }}</view>
            <button class="study-btn" @tap="loadMaterials()">重新加载资料</button>
          </view>
          <view v-if="materials.length" id="quick-course-materials">
            <MaterialList :items="materials" :favorites="favorites"
              :favorite-busy="favoriteState.loading || favoriteState.saving" @favorite="favorite" @preview="previewMaterial" />
          </view>
          <view v-else-if="!materialsPending && !materialsError" class="study-note">{{ chapterIndex ? '本章节暂无已发布资料' : '暂无已发布资料' }}</view>
        </view>
        <view class="learning-card detail-module detail-module-following study-stack">
          <view class="detail-main-heading"><text class="study-heading detail-section-title">个人资料与笔记</text><text class="study-tag">仅本机</text></view>
          <view class="study-actions personal-actions">
            <button class="study-btn" @tap="newEntry('file', course.id)">
              <text class="personal-action-icon" aria-hidden="true">＋</text><text>导入资料</text>
            </button>
            <button class="study-btn" @tap="newEntry('note', course.id)">
              <text class="personal-action-icon" aria-hidden="true">✎</text><text>写笔记</text>
            </button>
          </view>
          <view v-if="personal.length" class="personal-list">
            <MaterialList :items="personal" :favorites="favorites" @favorite="favorite" @preview="readEntry" />
          </view>
          <view v-else class="study-note">暂无个人资料或笔记</view>
        </view>
        <view class="learning-card detail-module detail-module-following detail-secondary study-stack">
          <view class="detail-main-heading"><text class="study-subtitle detail-subtitle">搜索课程原文</text><text v-if="session.mode === 'demo'" class="study-tag">模拟检索</text></view>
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
                <view class="material-title">{{ source.filename }}</view>
                <view class="study-caption">{{ sourceLocation(source) }}</view>
                <view class="study-text">{{ source.text }}</view>
                <button class="study-text-btn" @tap="openSearchSource(source)">查看原文 ›</button>
              </view>
            </template>
            <view v-else class="study-note">未找到相关原文，可以换个关键词。</view>
          </template>
        </view>
        <view class="learning-card detail-module detail-module-following detail-secondary detail-module-end study-stack">
          <view class="detail-main-heading"><text class="study-subtitle detail-subtitle">课程简介</text></view>
          <view class="study-text">{{ course.description || '暂无课程简介' }}</view>
        </view>
      </template>
      <StudyReview v-else-if="tab === 'review' && (session.mode === 'demo' || studyTools)" ref="review" :active="pageActive"
        :initial-tool="initialTool" @tool="selectReviewTool"
        :key="session.owner + ':' + course.id"
        :session="session" :course="course" :chapters="chapterOptions" :chapter-index="chapterIndex"
        :materials="reviewMaterials" :materials-pending="materialsPending" :materials-error="materialsError"
        :initial-question="noteQuestion" @chapter="selectChapter" @retry="loadMaterials()" @saved="notesSaved"
        @memory="openMemory" @practice="selectTab('practice')" />
      <view v-else-if="tab === 'review'" class="learning-card detail-module study-stack">
        <view v-if="checkingTools" role="status" class="study-note">正在连接课程复习服务…</view>
        <template v-else>
          <view v-if="capabilitiesLoaded" class="study-note" role="status">当前服务器尚未提供智能复习。请联系课程管理员确认服务版本和功能开关。</view>
          <view v-else class="study-note" role="status">未能确认这门课的复习服务状态，请重新连接。</view>
          <button class="study-btn" @tap="loadStudyTools(true)">重新连接</button>
        </template>
      </view>
      <view v-else-if="tab === 'feedback'" class="study-section detail-panel-alone study-stack">
        <view class="panel-title"><text class="study-heading detail-section-title">教师反馈</text></view>
        <view class="study-caption">反馈保存于本机，可在个人中心查看。</view>
        <StudySelect ref="feedbackSelect" label="反馈分类" :options="feedbackKinds" :value="kindIndex" @change="kindIndex = $event.detail.value" />
        <view class="feedback-composer">
          <text v-if="!feedback" class="feedback-hint" aria-hidden="true">描述你的问题或建议</text>
          <textarea v-model="feedback" class="feedback-input" maxlength="500" aria-label="反馈内容" :disable-default-padding="true" />
        </view>
        <view v-if="feedbackError" class="study-error">{{ feedbackError }}</view>
        <button class="study-btn is-primary submit" @tap="sendFeedback">提交反馈</button>
        <view v-for="item in feedbackRows" :key="item.id" class="feedback-row">
          <view class="study-caption">{{ item.kind }} · {{ localDate(item.createdAt) }}</view>
          <view class="study-text">{{ item.text }}</view>
        </view>
      </view>
      <PracticePanel v-if="practiceMounted" v-show="tab === 'practice'" ref="practicePanel" :key="session.owner + ':' + course.id" :course="course"
        :session="session" :chapters="chapters" />
    </template>
  </view>
  <CourseAssistant v-if="course && session && !loadError" ref="assistant" :session="session" :course="course"
    :start-view="assistantStartView" :active="pageActive" :source-epoch="contentEpoch" :study-tools="studyTools" @notes="openNotes" />
  <GuideSpotlight v-if="showQuickStart" :target="firstMaterialTarget" :step="2" :total="3"
    hint="点一份课程资料打开。" scroll-page @skip="finishQuickStart" />
</template>

<script setup>
import { computed, provide, ref, shallowRef } from 'vue'
import { memoryKey, useCourseMemory } from '../../api/memory.js'
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import StudyHeader from '../../components/StudyHeader.vue'
import StudySelect from '../../components/StudySelect.vue'
import StudyReview from '../../components/StudyReview.vue'
import CourseAssistant from '../../components/CourseAssistant.vue'
import GuideSpotlight from '../../components/GuideSpotlight.vue'
import MaterialList from '../../components/MaterialList.vue'
import PracticePanel from '../../components/PracticePanel.vue'
import { courseFavoriteState, refreshCourseFavorites, saveStudyFavorite, studyFavorites } from '../../api/favorites.js'
import { studentSession } from '../../api/session.js'
import { newId } from '../../utils/files.js'
import { getToken } from '../../utils/auth.js'
import { reviewTool, syncReviewRoute } from '../../utils/review-route.js'
import { materialUrl, searchCourseMaterials, sourceLocation, studyCapabilities, studyChapters, studyCourse, studyMaterials } from '../../api/study.js'
import { feedbackKinds, getWorkspace, localDate, readingProgress, sameReadingMaterial, submitFeedback } from '../../api/workspace.js'
import { courseTabs, markUsageGuideSeen, navigate, needsUsageGuide, newEntry, queueUsageGuideHomeStep, readEntry, tell } from '../../utils/study-ui.js'

const courseId = ref('')
const visitId = newId()
const course = shallowRef(null)
const session = shallowRef(null)
const workspace = shallowRef(null)
const tab = ref('materials')
const studyTools = ref(false)
const capabilitiesLoaded = ref(false)
const checkingTools = ref(false)
const tabs = [...courseTabs, { id: 'review', name: '智能复习' }]
const review = ref(null)
const initialTool = ref('notes')
const noteQuestion = shallowRef(null)
const chapterSelect = ref(null)
const feedbackSelect = ref(null)
const assistant = ref(null)
const practicePanel = ref(null)
const practiceMounted = ref(false)
const loading = ref(false)
const loadError = ref('')
const chapters = shallowRef([])
const selectedChapterId = ref(null)
const chaptersPending = ref(false)
const chaptersError = ref('')
const materials = shallowRef([])
const reviewMaterials = computed(() => session.value?.mode === 'demo'
  ? materials.value.filter(item => item.text) : materials.value)
const materialsPending = ref(false)
const materialsError = ref('')
const checkedAllMaterials = ref(false)
const quickStart = ref(false)
// #ifdef MP-WEIXIN
const firstMaterialTarget = '#quick-course-materials >>> .material-main'
// #endif
// #ifndef MP-WEIXIN
const firstMaterialTarget = '#quick-course-materials .material-main'
// #endif
const keyword = ref('')
const submittedQuery = ref('')
const searchResults = shallowRef([])
const searchPending = ref(false)
const searchError = ref('')
const contentEpoch = ref(0)
let materialSequence = 0
let materialTask
let refreshOnShow = false
let chaptersLoadedAt = 0
let materialsNeedRefresh = true
const assistantStartView = ref('')
const pageActive = ref(true)
provide(memoryKey, useCourseMemory(() => session.value, () => course.value,
  () => pageActive.value && studyTools.value && !!course.value))

function openMemory() {
  if (!sessionChanged() && pageActive.value) assistant.value?.openMemory()
}
const kindIndex = ref(0)
const feedback = ref('')
const feedbackError = ref('')
const chapterOptions = computed(() => [{ id: null, title: '全部章节' }, ...chapters.value])
const chapterIndex = computed(() => Math.max(0, chapterOptions.value.findIndex(chapter => sameId(chapter.id, selectedChapterId.value))))
const personal = computed(() => workspace.value?.library.filter(item => item.courseId === courseId.value) || [])
const feedbackRows = computed(() => workspace.value?.feedback.filter(item => item.courseId === courseId.value).slice(0, 4) || [])
const favoriteState = computed(() => courseFavoriteState(session.value))
const favorites = computed(() => studyFavorites(session.value, workspace.value))
const showQuickStart = computed(() => quickStart.value && pageActive.value && tab.value === 'materials' &&
  !loading.value && !loadError.value && !chaptersPending.value && !materialsPending.value &&
  !materialsError.value && materials.value.length > 0)
const recentReading = computed(() => {
  const progress = readingProgress(workspace.value, courseId.value)
  if (!progress || progress.origin !== session.value?.mode) return null
  if (checkedAllMaterials.value && chapterIndex.value === 0 && !materials.value.some(item => sameReadingMaterial(progress, item))) return null
  return progress
})

onLoad(options => {
  if (!/^[1-9]\d*$/.test(options?.id || '')) {
    loadError.value = '课程编号无效'
    return
  }
  courseId.value = options.id
  quickStart.value = options.quickStart === '1' && needsUsageGuide()
  if (options.ask === '1') assistantStartView.value = 'chat'
  if (options.ask === 'history') assistantStartView.value = 'history'
  if (options.tab === 'review') {
    initialTool.value = reviewTool(options)
    selectTab('review')
  }
  if (options.tab === 'practice') selectTab('practice')
  load()
})

onUnload(() => { contentEpoch.value++; cancelMaterials(); leaveGuidedCourse(2) })

onHide(() => {
  pageActive.value = false
  noteQuestion.value = null
  refreshOnShow = true
  if (session.value?.mode === 'live' && course.value) {
    contentEpoch.value++
    cancelMaterials()
  }
})

onShow(async () => {
  pageActive.value = true
  if (!session.value) return
  if (sessionChanged()) {
    studyTools.value = false
    capabilitiesLoaded.value = false
    initialTool.value = 'notes'
    course.value = null
    chapters.value = []
    materials.value = []
    chaptersLoadedAt = 0
    materialsNeedRefresh = true
    checkedAllMaterials.value = false
    void load()
    return
  }
  workspace.value = getWorkspace(session.value)
  void refreshCourseFavorites(session.value)
  if (!refreshOnShow || session.value.mode !== 'live' || !course.value) return
  refreshOnShow = false

  contentEpoch.value++
  cancelMaterials()
  materialsPending.value = false
  chaptersPending.value = false
  submittedQuery.value = ''
  searchResults.value = []
  searchError.value = ''
  searchPending.value = false
  if (!chaptersLoadedAt || Date.now() - chaptersLoadedAt >= 15000) void loadChapters()
  materialsNeedRefresh = true
  void loadStudyTools()
  if (tab.value === 'materials' || tab.value === 'review') void loadMaterials()
})

async function load() {
  if (loading.value) return
  loadError.value = ''
  loading.value = true
  const epoch = ++contentEpoch.value
  try {
    const active = await studentSession()
    if (epoch !== contentEpoch.value) return
    session.value = active
    workspace.value = getWorkspace(active)
    // Each endpoint independently checks the course permission. Start the reads together;
    // the page remains gated on the course response and fills in sections as they arrive.
    const target = { id: courseId.value, name: '' }
    const courseRequest = studyCourse(active, target.id, visitId)
    void loadChapters(target)
    if (tab.value === 'materials' || tab.value === 'review') void loadMaterials(target)
    const loadedCourse = await courseRequest
    if (epoch !== contentEpoch.value || sessionChanged()) return
    course.value = loadedCourse
    void loadStudyTools()
    materials.value = materials.value.map(item => ({ ...item, courseName: course.value.name }))
    void refreshCourseFavorites(active)
  } catch (error) {
    if (epoch === contentEpoch.value) {
      contentEpoch.value++
      cancelMaterials()
      course.value = null
      chapters.value = []
      chaptersLoadedAt = 0
      materials.value = []
      materialsNeedRefresh = true
      checkedAllMaterials.value = false
      chaptersPending.value = false
      materialsPending.value = false
      loadError.value = error.message
    }
  } finally {
    loading.value = false
  }
}

function sameId(left, right) {
  return left == null || right == null ? left == null && right == null : String(left) === String(right)
}

async function loadChapters(target = course.value) {
  if (chaptersPending.value) return
  chaptersPending.value = true
  chaptersError.value = ''
  const epoch = contentEpoch.value
  try {
    const updated = await studyChapters(session.value, target)
    if (epoch !== contentEpoch.value || sessionChanged()) return
    const selectedId = selectedChapterId.value
    chapters.value = updated
    chaptersLoadedAt = Date.now()
    if (selectedId != null && !updated.some(chapter => sameId(chapter.id, selectedId))) {
      selectedChapterId.value = null
      materials.value = []
      checkedAllMaterials.value = false
      materialsNeedRefresh = true
      if (tab.value === 'materials' || tab.value === 'review') void loadMaterials(target)
    }
  } catch (error) {
    if (epoch === contentEpoch.value) chaptersError.value = error.message
  } finally {
    if (epoch === contentEpoch.value) chaptersPending.value = false
  }
}

function selectChapter(event) {
  const chapter = event.option || chapterOptions.value[event.detail.value]
  if (!chapter || sameId(chapter.id, selectedChapterId.value)) return
  selectedChapterId.value = chapter.id
  materials.value = []
  checkedAllMaterials.value = false
  void loadMaterials()
}

function sessionChanged() {
  return session.value?.mode === 'demo' ? !!getToken() :
    session.value?.mode === 'live' && getToken() !== session.value.token
}

async function loadMaterials(target = course.value) {
  const sequence = ++materialSequence
  materialTask?.abort?.()
  materialTask = null
  materialsNeedRefresh = true
  materialsPending.value = true
  materialsError.value = ''
  const epoch = contentEpoch.value
  const chapterId = selectedChapterId.value
  try {
    const updated = await studyMaterials(session.value, target, chapterId, task => { materialTask = task })
    if (sequence === materialSequence && epoch === contentEpoch.value && !sessionChanged()) {
      materials.value = updated.map(item => ({ ...item, courseName: course.value?.name || item.courseName }))
      materialsNeedRefresh = false
      checkedAllMaterials.value = chapterId === null
      if (checkedAllMaterials.value && !updated.length) leaveGuidedCourse(2)
    }
  } catch (error) {
    if (sequence === materialSequence && epoch === contentEpoch.value) {
      if ([401, 403, 404].includes(error.code) || sessionChanged()) {
        materials.value = []
        checkedAllMaterials.value = false
      }
      materialsError.value = error.message
    }
  } finally {
    if (sequence === materialSequence && epoch === contentEpoch.value) {
      materialsPending.value = false
      materialTask = null
    }
  }
}

function cancelMaterials() {
  materialSequence++
  materialTask?.abort?.()
  materialTask = null
  materialsPending.value = false
}

function finishQuickStart() {
  if (!quickStart.value) return
  quickStart.value = false
  markUsageGuideSeen()
}

function leaveGuidedCourse(lastStep) {
  if (!quickStart.value) return
  quickStart.value = false
  queueUsageGuideHomeStep(lastStep)
}

async function loadStudyTools(fresh = false) {
  if (session.value?.mode !== 'live' || !course.value) return
  const epoch = contentEpoch.value
  checkingTools.value = true
  const caps = await studyCapabilities(session.value, course.value.id, { fresh }).catch(() => null)
  if (epoch !== contentEpoch.value || sessionChanged()) return
  checkingTools.value = false
  capabilitiesLoaded.value = !!caps?.capabilitiesLoaded
  studyTools.value = !!caps?.studyTools
}

function openNotes(question) {
  if (!studyTools.value || !pageActive.value || sessionChanged()) return
  noteQuestion.value = question
  selectTab('review')
  // #ifdef H5
  document.querySelector('uni-page')?.scrollTo(0, 0)
  // #endif
  // #ifndef H5
  uni.pageScrollTo({ scrollTop: 0, duration: 0 })
  // #endif
}

function notesSaved() {
  if (!sessionChanged()) workspace.value = getWorkspace(session.value)
}

function selectReviewTool(tool) {
  if (tab.value !== 'review' || !pageActive.value || sessionChanged()) return
  initialTool.value = tool
  syncReviewRoute(courseId.value, 'review', tool)
}

function selectTab(id) {
  if (course.value && pageActive.value && !sessionChanged() && (id === 'review' || tab.value === 'review')) {
    syncReviewRoute(courseId.value, id, initialTool.value)
  }
  if (id !== 'review') {
    initialTool.value = 'notes'
    noteQuestion.value = null
  }
  if (id !== 'materials') finishQuickStart()
  if (id === 'practice') practiceMounted.value = true
  // #ifdef H5
  // A sticky tab change should show the beginning of the new section.
  if (tab.value !== id) document.querySelector('.study-detail')?.closest('uni-page')?.scrollTo(0, 0)
  // #endif
  tab.value = id
  if ((id === 'materials' || id === 'review') && course.value && materialsNeedRefresh && !materialsPending.value) void loadMaterials()
}

function backWithinCourse() {
  for (const control of [chapterSelect.value, feedbackSelect.value]) {
    if (control?.isOpen()) { control.close(); return true }
  }
  if (assistant.value?.back()) return true
  if (tab.value === 'review' && review.value?.back()) return true
  return tab.value === 'practice' && !!practicePanel.value?.back()
}

function previewMaterial(entry) {
  if (!quickStart.value) return readEntry(entry)
  navigate(materialUrl(entry) + '&quickStart=1', () => leaveGuidedCourse(3))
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
    const result = await searchCourseMaterials(session.value, course.value, query)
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
  readEntry({ origin: session.value.mode, id: source.materialId, courseId: course.value.id, version: source.version }, source.chunkId)
}

function resumeReading() {
  const progress = recentReading.value
  if (progress) navigate(materialUrl(progress) + '&resume=1')
}

async function favorite(entry, enabled) {
  if (quickStart.value) return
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
