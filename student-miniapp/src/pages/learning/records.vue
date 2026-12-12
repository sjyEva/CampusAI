<template>
  <StudyHeader back title="练习记录" :mode="session?.mode" :show-profile="false" />
  <view class="study-page learning-page">
    <view v-if="!courseId" class="study-note">请从课程内打开记录。</view>
    <view v-if="courseId && loading && !session" class="study-note">正在读取练习记录…</view>
    <view v-if="loadError" class="study-section">
      <view class="study-error" role="alert">{{ loadError }}</view>
      <button class="study-btn" :disabled="loading" @tap="load">重新读取</button>
    </view>
    <template v-if="session">
      <view class="study-section learning-head record-context">
        <text class="study-subtitle record-course">{{ courseName }}</text>
        <text v-if="session.mode === 'demo'" class="study-tag">模拟练习记录</text>
      </view>
      <view v-if="selected" class="study-section study-stack">
        <button class="study-text-btn study-back record-back" @tap="selected = null">
          <view class="study-back-icon" /><text>返回记录</text>
        </button>
        <template v-if="attempt">
          <view class="study-small">{{ selected.chapterTitle || attempt.chapterTitle }} · {{ localDate(attempt.createdAt) }}</view>
          <PracticeReview :attempt="attempt" :question-id="selected.questionId" />
          <button class="study-btn record-back" @tap="openPractice(attempt)">回课程练习</button>
        </template>
        <view v-else class="study-note">这条记录已不可用。</view>
      </view>
      <template v-else>
        <view class="study-tabs" aria-label="练习记录分类">
          <button v-for="item in practiceRecordTabs" :key="item.id" class="study-tab" :class="{ active: tab === item.id }"
            :aria-pressed="tab === item.id" @tap="changeTab(item.id)">{{ item.name }}</button>
        </view>
        <view class="study-section study-stack">
          <picker class="record-chapter-filter" :range="chapterOptions" range-key="title" :value="chapterIndex"
            :disabled="chapterOptions.length < 2" @change="selectChapter">
            <view class="study-field study-picker" aria-label="按章节筛选">
              <text>章节</text><text class="record-chapter-name">{{ chapterOptions[chapterIndex].title }} ›</text>
            </view>
          </picker>
          <input v-model="query" class="study-field record-search" type="text" confirm-type="search"
            aria-label="搜索练习记录" placeholder="搜索章节或题目" />
          <text class="study-small" v-if="ready[tab]">{{ visible.length }} 条记录</text>
          <view v-if="!ready[tab] && loading" class="study-note">正在读取记录…</view>
          <view v-else-if="ready[tab] && !visible.length" class="study-note">
            {{ query.trim() || chapterIndex ? '没有匹配的记录' : emptyNotes[tab] }}
          </view>
          <button v-for="row in visible" :key="row.key" class="learning-item" @tap="openRecord(row)">
            <view class="learning-item-copy">
              <view class="study-subtitle">{{ row.title }}</view>
              <view class="study-small">{{ row.summary }}</view>
            </view>
            <view class="study-arrow" />
          </button>
        </view>
      </template>
    </template>
  </view>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue'
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import { listAttempts, listWrongQuestions, practiceChapterOptions, practiceRecordMatchesChapter } from '../../api/learning.js'
import { studentSession } from '../../api/session.js'
import { studyChapters, studyCourse } from '../../api/study.js'
import { localDate } from '../../api/workspace.js'
import { getToken } from '../../utils/auth.js'
import PracticeReview from '../../components/PracticeReview.vue'
import StudyHeader from '../../components/StudyHeader.vue'
import { navigate, practiceRecordTabs } from '../../utils/study-ui.js'

const emptyNotes = {
  practice: '本课程暂无作答记录。完成一次课后练习后会显示。',
  wrong: '本课程暂无错题。最近一次作答正确的题目会从这里移除。'
}
const session = shallowRef(null)
const tab = ref('practice')
const courseId = ref('')
const query = ref('')
const attempts = ref([])
const wrong = ref([])
const chapters = ref([])
const courseName = ref('')
const selectedChapter = ref(null)
const selected = ref(null)
const loading = ref(false)
const loadError = ref('')
const ready = ref({ practice: false, wrong: false })
let loadSequence = 0

const attempt = computed(() => selected.value ? (
  attempts.value.find(item => item.id === selected.value.id) ||
  wrong.value.find(item => item.attempt.id === selected.value.id)?.attempt
) : null)
const chapterOptions = computed(() => practiceChapterOptions(chapters.value, attempts.value))
const chapterIndex = computed(() => {
  const current = selectedChapter.value
  if (!current) return 0
  return Math.max(0, chapterOptions.value.findIndex((chapter, index) => index > 0 &&
    (current.id != null ? chapter.id != null && String(chapter.id) === String(current.id) : chapter.title === current.title)))
})
const chapterFilter = computed(() => chapterIndex.value ? chapterOptions.value[chapterIndex.value] : null)
const visible = computed(() => {
  const key = query.value.trim().toLowerCase()
  const scope = chapterFilter.value
  let rows
  if (tab.value === 'practice') {
    rows = attempts.value.filter(item => practiceRecordMatchesChapter(item, scope)).map(item => ({
      id: item.id, key: item.id, title: item.chapterTitle,
      summary: [localDate(item.createdAt), item.score + ' 分'].join(' · ')
    }))
  } else {
    const options = chapterOptions.value.slice(1)
    rows = wrong.value.filter(({ attempt, item }) => practiceRecordMatchesChapter(attempt, scope, item))
      .map(({ key, attempt, item }) => {
        const chapter = scope || options.find(option => practiceRecordMatchesChapter(attempt, option, item))
        const chapterTitle = chapter?.title || attempt.chapterTitle
        return {
          id: attempt.id, key, questionId: item.id, title: item.prompt, chapterTitle,
          summary: [chapterTitle, localDate(attempt.createdAt)].join(' · ')
        }
      })
  }
  return key ? rows.filter(row => (row.title + ' ' + row.summary).toLowerCase().includes(key)) : rows
})

onLoad(options => {
  const id = String(options?.courseId ?? '')
  if (!/^[1-9]\d*$/.test(id)) return
  if (options?.tab === 'questions') {
    uni.redirectTo({ url: '/pages/courses/detail?id=' + id + '&ask=history' })
    return
  }
  courseId.value = id
  if (options?.tab === 'wrong') tab.value = 'wrong'
})
onShow(load)
onHide(cancelLoad)
onUnload(cancelLoad)

function cancelLoad() {
  loadSequence++
  loading.value = false
}

async function load() {
  if (!courseId.value || loading.value) return
  const sequence = ++loadSequence
  loading.value = true
  loadError.value = ''
  try {
    const active = await studentSession()
    if (sequence !== loadSequence) return
    if (session.value?.owner !== active.owner || session.value?.token !== active.token) {
      session.value = null
      selected.value = null
      selectedChapter.value = null
      chapters.value = []
      attempts.value = []
      wrong.value = []
      ready.value = { practice: false, wrong: false }
      query.value = ''
    }
    const course = await studyCourse(active, courseId.value)
    if (sequence !== loadSequence) return
    courseName.value = course.name
    session.value = active
    void loadChapters(active, course, sequence)
    const results = await Promise.allSettled([
      loadRows(active, course.id, sequence, 'practice', attempts, listAttempts),
      loadRows(active, course.id, sequence, 'wrong', wrong, listWrongQuestions)
    ])
    const failure = results.find(result => result.status === 'rejected')
    if (failure) throw failure.reason
  } catch (error) {
    if (sequence === loadSequence) {
      if ([401, 403, 404].includes(error.code) || (session.value?.mode === 'live' && getToken() !== session.value.token)) {
        session.value = null
        attempts.value = []
        wrong.value = []
        ready.value = { practice: false, wrong: false }
      }
      loadError.value = error.message
    }
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}

async function loadRows(active, course, sequence, kind, rows, requestRows) {
  const result = await requestRows(active, course)
  if (sequence !== loadSequence || (active.mode === 'live' && getToken() !== active.token)) return
  rows.value = result
  ready.value[kind] = true
}

async function loadChapters(active, course, sequence) {
  try {
    const result = await studyChapters(active, course)
    if (sequence === loadSequence) chapters.value = result
  } catch {
    // Saved practice records also provide chapter options when the catalogue is unavailable.
  }
}

function selectChapter(event) {
  const index = Number(event.detail.value)
  selectedChapter.value = index > 0 ? chapterOptions.value[index] || null : null
}

function changeTab(value) {
  tab.value = value
  query.value = ''
}

function openRecord(row) {
  selected.value = { id: row.id, questionId: row.questionId, chapterTitle: row.chapterTitle }
}

function openPractice(item) {
  navigate('/pages/courses/detail?id=' + encodeURIComponent(item.courseId) + '&tab=practice')
}
</script>
