<template>
  <scroll-view id="tour-rehearsal-scroll" class="tour-rehearsal" scroll-y :scroll-top="rehearsalScroll" @scroll="trackRehearsalScroll">
    <view class="study-nav" :style="{ paddingTop: metrics.status + 'px', '--study-nav-row': metrics.rowHeight + 'px' }">
      <view class="nav" :style="{ minHeight: metrics.rowHeight + 'px' }">
        <view class="leading">
          <button v-if="!homeView" class="study-text-btn study-back back" aria-label="返回使用引导" @tap="emit('close')">
            <view class="study-back-icon" />
          </button>
          <view v-if="homeView" class="avatar" aria-hidden="true">
            <view class="avatar-face">同</view>
          </view>
        </view>
        <view class="nav-title">
          <text class="name">{{ heading }}</text><text class="mode">模拟演练</text>
        </view>
      </view>
    </view>
    <view v-if="showingAssistant" id="tour-cue-slot" class="tour-cue-space" />

    <view v-if="homeView" class="study-page study-home">
      <view class="study-section fold home-todos">
        <view class="home-section-header">
          <view class="fold-heading">
            <view class="fold-title">
              <view class="study-heading section-title todo-heading">
                <text class="home-title-label">待办清单</text>
                <text class="home-title-caption">TO DO LIST</text>
              </view>
              <text class="study-small fold-count">已完成 0 / 1</text>
            </view>
            <view class="study-text-btn fold-toggle"><view class="fold-chevron" /></view>
          </view>
          <view class="section-guide-copy">记录学习任务，完成后打勾。</view>
        </view>
      </view>
      <view class="study-section fold home-catalog">
        <view class="home-section-header catalog-header">
          <view class="fold-heading">
            <view class="fold-title">
              <view class="study-heading section-title catalog-heading">
                <text>课程列表</text>
                <text class="home-title-caption">COURSE LIST</text>
              </view>
              <text class="study-small fold-count">{{ joined ? '1 门' : '0 门' }}</text>
            </view>
            <view class="catalog-controls">
              <button id="tour-catalog-add" class="study-btn catalog-icon course-add" aria-label="添加课程" @tap="open('join')">
                <view class="catalog-icon-face"><view class="catalog-glyph plus-glyph" /></view>
              </button>
              <view class="study-btn catalog-icon"><view class="catalog-icon-face"><view class="catalog-glyph search-glyph" /></view></view>
              <view class="study-text-btn fold-toggle"><view class="fold-chevron is-open" /></view>
            </view>
          </view>
          <view class="section-guide-copy">查找已加入的课程，进入后查看资料与练习。</view>
        </view>
        <view v-if="joined" id="tour-enrolled" class="course-row course-entry">
          <view class="study-mark" />
          <view class="course-copy">
            <view class="study-subtitle">{{ courseName }}</view>
            <view class="study-caption code">PM201 · 演练课程</view>
          </view>
          <view class="study-arrow" />
        </view>
        <view v-else class="study-note">暂无已选课程</view>
      </view>
    </view>

    <view v-if="courseView" class="study-page study-detail with-assistant">
      <view class="course-head">
        <view class="study-mark" />
        <view class="course-hero">
          <view class="study-caption code">PM201</view><view class="course-title">{{ courseName }}</view><view class="study-small">林老师</view>
        </view>
      </view>
      <view class="study-tabs" aria-label="课程功能">
        <button v-for="item in courseTabs" :id="'tour-tab-' + item.id" :key="item.id" class="study-tab"
          :class="{ active: tab === item.id }" :aria-pressed="tab === item.id" @tap="selectCourseTab(item.id)">{{ item.name }}</button>
      </view>
      <template v-if="tab === 'materials'">
        <view class="learning-card detail-module study-stack">
          <view class="detail-main-heading">
            <text class="study-heading detail-section-title">课程资料</text><text class="study-tag">演练资料</text>
          </view>
          <view class="study-field study-picker"><text>按章节查看</text><text>全部章节 ›</text></view>
          <view class="material-row">
            <button id="tour-lesson" class="material-main" @tap="screen === 'materials' && open('save')">
              <text class="material-type">PDF</text>
              <view class="material-meta">
                <view class="material-title">{{ lessonName }}</view><view class="study-small">第 1 章 · {{ chapterName }}</view>
              </view>
              <view class="study-arrow" />
            </button>
            <text class="study-text-btn material-star">{{ saved ? '★' : '☆' }}</text>
          </view>
        </view>
        <view class="learning-card detail-module detail-module-following study-stack">
          <view class="detail-main-heading"><text class="study-heading detail-section-title">个人资料与笔记</text><text class="study-tag">仅本机</text></view>
          <view class="study-actions personal-actions">
            <view class="study-btn"><text class="personal-action-icon">＋</text><text>导入资料</text></view>
            <view class="study-btn"><text class="personal-action-icon">✎</text><text>写笔记</text></view>
          </view>
          <view class="study-note">暂无个人资料或笔记</view>
        </view>
        <view class="learning-card detail-module detail-module-following detail-secondary study-stack">
          <view class="detail-main-heading"><text class="study-subtitle detail-subtitle">搜索课程原文</text><text class="study-tag">模拟检索</text></view>
          <view class="material-search">
            <view class="study-field search">输入知识点或关键词</view><button class="study-btn" disabled>搜索</button>
          </view>
        </view>
        <view class="learning-card detail-module detail-module-following detail-secondary detail-module-end study-stack">
          <view class="detail-main-heading"><text class="study-subtitle detail-subtitle">课程简介</text></view>
          <view class="study-text">学习项目计划、里程碑与阶段交付。</view>
        </view>
      </template>
      <view v-else-if="tab === 'feedback'" class="study-section detail-panel-alone study-stack">
        <view class="panel-title"><text class="study-heading detail-section-title">教师反馈</text><text class="study-tag">本机演示</text></view>
        <view class="study-caption">反馈保存于本机，可在个人中心查看。</view>
        <view id="tour-feedback-form" class="study-stack">
          <StudySelect label="反馈分类" :options="feedbackKinds" :value="kindIndex" @change="kindIndex = $event.detail.value" />
          <view class="feedback-composer">
            <text v-if="!feedbackDraft" class="feedback-hint" aria-hidden="true">描述你的问题或建议</text>
            <textarea v-model="feedbackDraft" class="feedback-input" maxlength="500" aria-label="反馈内容" :disable-default-padding="true" />
          </view>
          <button id="tour-send-feedback" class="study-btn is-primary submit" :disabled="!feedbackDraft.trim()" @tap="saveFeedback">提交反馈</button>
        </view>
        <view v-if="feedbackRecord" id="tour-feedback-record" class="feedback-row">
          <view class="study-caption">{{ feedbackRecord.kind }} · 已提交演练反馈</view>
          <view class="study-text">{{ feedbackRecord.text }}</view>
        </view>
      </view>
      <view v-else class="study-section detail-panel-alone study-stack practice-panel">
        <view class="learning-head">
          <text class="study-heading">课后练习</text><text class="study-tag">模拟题库 · 本机判分</text>
        </view>
        <view v-if="screen === 'quiz'" id="tour-quiz" class="study-stack">
          <view class="study-small">{{ practiceScopes[1] }} · 已答 {{ selected === null ? 0 : 1 }} / 1</view>
          <view class="learning-card study-stack">
            <view class="study-small">第 1 题 · 单选</view>
            <view class="study-subtitle">{{ quizPrompt }}</view>
            <radio-group @change="selected = Number($event.detail.value)">
              <label v-for="(choice, index) in choices" :key="choice" class="practice-option" :class="{ 'is-selected': selected === index }">
                <radio class="practice-radio" :value="String(index)" :checked="selected === index" color="#161513" />
                <text>{{ choice }}</text>
              </label>
            </radio-group>
          </view>
          <view class="study-actions">
            <button id="tour-submit-quiz" class="study-btn is-primary" :disabled="selected === null"
              @tap="selected !== null && open('result')">提交答案</button>
          </view>
        </view>
        <template v-else>
          <PracticeReview :attempt="attempt" />
          <view class="study-actions">
            <button id="tour-practice-records" class="study-btn" @tap="open('wrongTab')">练习记录</button>
          </view>
        </template>
      </view>
    </view>
    <view v-if="courseView" class="study-btn is-primary study-launcher" aria-hidden="true">
      <text class="dots">···</text>课程问答
    </view>

    <view v-if="reading" class="study-page study-reader with-assistant">
      <view class="study-section study-stack">
        <view class="study-heading">{{ lessonName }}</view>
        <view class="study-small">{{ courseName }} · 第 1 章</view>
        <view class="study-actions">
          <text class="study-btn is-primary">下载原件</text><text class="study-btn">打开原文件</text>
          <button id="tour-star" class="study-btn" :aria-pressed="saved" @tap="screen === 'save' && open('saved')">{{ saved ? '已收藏' : '收藏' }}</button>
        </view>
      </view>
      <view v-if="showingCitation" id="tour-cited-passage" class="study-section citation">
        <view class="study-caption">第 2 页 · 原文片段</view>
        <view class="study-text">{{ passage }}</view>
      </view>
      <view class="study-section study-stack">
        <view class="flip">
          <text class="study-btn">上一页</text>
          <text class="study-small">第 {{ showingCitation ? 2 : 1 }} 页 / 2</text>
          <text class="study-btn">下一页</text>
        </view>
        <view class="tour-document">
          <view class="study-subtitle">{{ showingCitation ? '里程碑' : '从计划到交付' }}</view>
          <view v-if="!showingCitation" class="tour-milestones">
            <view v-for="label in ['立项', '评审', '交付']" :key="label"><view /><text>{{ label }}</text></view>
          </view>
          <view v-else class="study-text">{{ passage }}</view>
        </view>
      </view>
      <view v-if="showingAssistant" class="assistant-backdrop" aria-hidden="true" />
      <button v-if="!showingAssistant" id="tour-launcher" class="study-btn is-primary study-launcher" @tap="screen === 'launcher' && open('ask')">
        <text class="dots">···</text>课程问答
      </button>
      <view v-else id="tour-assistant-panel" class="study-assistant tour-assistant">
        <view class="assistant-head">
          <text class="study-subtitle">课程问答</text><text class="study-tag">演练</text>
          <text class="study-text-btn assistant-close">历史</text>
          <text class="study-text-btn assistant-close">收起</text>
        </view>
        <view class="study-caption context">正在阅读：{{ lessonName }}</view>
        <view class="conversation">
          <view v-if="screen === 'ask'" class="study-note">可以就本课程的资料提问。</view>
          <view v-else class="turn">
            <view class="question study-text">{{ question }}</view>
            <view id="tour-answer-block" class="answer study-text">
              <view class="study-caption">演示回答</view>
              <view>{{ answer }}</view>
              <view class="source">
                <view class="source-name">{{ lessonName }}</view>
                <view class="study-caption">第 2 页</view>
                <view class="study-actions">
                  <button class="study-text-btn source-action" @tap="excerptOpen = !excerptOpen">{{ excerptOpen ? '收起片段' : '查看片段' }}</button>
                  <button id="tour-citation" class="study-text-btn source-action" @tap="open('citation')">打开原资料</button>
                </view>
                <view v-if="excerptOpen" class="excerpt study-text">{{ passage }}</view>
              </view>
            </view>
          </view>
        </view>
        <view v-if="screen === 'ask'" class="study-actions examples">
          <button id="tour-ask" class="study-btn example" @tap="open('answer')">{{ question }}</button>
        </view>
        <view class="composer">
          <view class="study-field question-input">输入课程问题</view><button class="study-btn is-primary send" disabled>发送</button>
        </view>
      </view>
    </view>

    <view v-if="recordsView" class="study-page learning-page">
      <view class="study-section learning-head record-context">
        <text class="study-subtitle record-course">{{ courseName }}</text>
        <text class="study-tag">模拟练习记录</text>
      </view>
      <view class="study-tabs" aria-label="练习记录分类">
        <button v-for="item in practiceRecordTabs" :id="'tour-records-' + item.id" :key="item.id" class="study-tab"
          :class="{ active: tab === item.id }" :aria-pressed="tab === item.id" @tap="selectRecordTab(item.id)">{{ item.name }}</button>
      </view>
      <view id="tour-record-list" class="study-section study-stack">
        <StudySelect class="record-chapter-filter" label="章节" :options="practiceScopes" :value="recordChapterIndex"
          @change="recordChapterIndex = $event.detail.value" />
        <input v-model="recordQuery" class="study-field record-search" type="text" confirm-type="search"
          aria-label="搜索练习记录" placeholder="搜索章节或题目" />
        <text class="study-small">{{ recordVisible ? '1' : '0' }} 条记录</text>
        <view v-if="recordVisible" class="learning-item">
          <view class="learning-item-copy">
            <view class="study-subtitle">{{ record.title }}</view>
            <view class="study-small">{{ record.detail }}</view>
          </view>
          <view class="study-arrow" />
        </view>
        <view v-else class="study-note">{{ recordQuery.trim() ? '没有匹配的记录' : '本次没有错题' }}</view>
      </view>
    </view>

  </scroll-view>
  <CourseJoin v-if="screen === 'join'" :session="exampleSession" rehearsal
    @close="open('catalog')" @rehearsed="confirmJoin" @skip-tour="emit('close')" />
  <GuideSpotlight v-else :key="excerptOpen + ':' + recordVisible" :target="scene.target" :step="scene.step" :total="module.total"
    :title="module.name" :hint="hint" :continue-label="scene.complete ? '完成' : ''" exit-label="退出"
    :keep-clear="showingAssistant ? '#tour-assistant-panel' : ''" :cue-slot="showingAssistant ? '#tour-cue-slot' : ''"
    scroll-container="#tour-rehearsal-scroll" @scroll-target="rehearsalScroll = $event"
    @continue="emit('close')" @skip="emit('close')" />
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import CourseJoin from './CourseJoin.vue'
import GuideSpotlight from './GuideSpotlight.vue'
import PracticeReview from './PracticeReview.vue'
import StudySelect from './StudySelect.vue'
import { feedbackKinds } from '../api/workspace.js'
import { courseTabs, navigationMetrics, practiceRecordTabs } from '../utils/study-ui.js'

const props = defineProps({ module: { type: Object, required: true } })
const emit = defineEmits(['close'])
const metrics = ref(navigationMetrics())
function refreshMetrics() { metrics.value = navigationMetrics() }
onMounted(() => uni.onWindowResize?.(refreshMetrics))
onUnmounted(() => uni.offWindowResize?.(refreshMetrics))
const exampleSession = { mode: 'demo', owner: 'rehearsal' }
const scenes = {
  catalog: { page: 'home', step: 1, target: '#tour-catalog-add', hint: '点加号打开加课窗口。' },
  join: { page: 'home' },
  enrolled: { page: 'home', step: 3, target: '#tour-enrolled', hint: '演练课程已出现在列表里。', complete: true },
  materials: { page: 'course', step: 1, target: '#tour-lesson', hint: '点开项目计划讲义。' },
  save: { page: 'reader', step: 2, target: '#tour-star', hint: '点收藏，留作复习。' },
  saved: { page: 'reader', step: 2, target: '#tour-star', hint: '可在个人中心的「我的收藏」回看。', complete: true },
  launcher: { page: 'reader', step: 1, target: '#tour-launcher', hint: '点开课程问答。' },
  ask: { page: 'reader', step: 2, target: '#tour-ask', hint: '点示例问题试试。' },
  answer: { page: 'reader', step: 3, target: '#tour-answer-block', hint: '点「打开原资料」核对引用。' },
  citation: { page: 'reader', step: 3, target: '#tour-cited-passage', hint: '这是回答引用的原文。', complete: true },
  quiz: { page: 'course', tab: 'practice', step: 1, target: '#tour-quiz', hint: '选一个答案并提交。' },
  result: { page: 'course', tab: 'practice', step: 2, target: '#tour-practice-records', hint: '点练习记录，回看本次作答。' },
  wrongTab: { page: 'records', tab: 'practice', step: 3, target: '#tour-records-wrong', hint: '切换到课后错题。' },
  reviewWrong: { page: 'records', tab: 'wrong', step: 3, target: '#tour-record-list', hint: '可按章节复查错题。', complete: true },
  feedbackTab: { page: 'course', step: 1, target: '#tour-tab-feedback', hint: '打开教师反馈。' },
  feedback: { page: 'course', tab: 'feedback', step: 2, target: '#tour-feedback-form', hint: '提交示例反馈，也可以先修改。' },
  feedbackSaved: { page: 'course', tab: 'feedback', step: 2, target: '#tour-feedback-record', hint: '本次演练反馈已显示。', complete: true }
}
const courseName = '软件项目管理'
const lessonName = '项目计划讲义'
const chapterName = '项目计划'
const question = '里程碑用来做什么？'
const answer = '用来检查是否交付了可核对的阶段成果。'
const passage = '里程碑用于检查阶段成果，每个节点对应可核对的交付物。'
const quizPrompt = '里程碑应对应什么？'
const choices = ['可核对的交付物', '随意选择的时间点']
const practiceScopes = ['全部章节', '第 1 章 · ' + chapterName]

const screen = ref(props.module.start)
const rehearsalScroll = ref(0)
const joined = computed(() => screen.value === 'enrolled')
const saved = computed(() => screen.value === 'saved')
const excerptOpen = ref(false)
const selected = ref(null)
const kindIndex = ref(0)
const feedbackDraft = ref('希望增加一个里程碑的课堂案例。')
const feedbackRecord = ref(null)
const recordQuery = ref('')
const recordChapterIndex = ref(0)
const scene = computed(() => scenes[screen.value])
const hint = computed(() => screen.value === 'quiz' && selected.value !== null ? '确认答案后，再点提交。' : scene.value.hint)
const homeView = computed(() => scene.value.page === 'home')
const reading = computed(() => scene.value.page === 'reader')
const courseView = computed(() => scene.value.page === 'course')
const recordsView = computed(() => scene.value.page === 'records')
const tab = computed(() => scene.value.tab || 'materials')
const showingAssistant = computed(() => ['ask', 'answer'].includes(screen.value))
const showingCitation = computed(() => screen.value === 'citation')
const heading = computed(() => ({
  home: 'CampusAI', course: '课程详情', reader: '资料预览', records: '练习记录'
})[scene.value.page])
const correct = computed(() => selected.value === 0)
const attempt = computed(() => ({
  score: correct.value ? 100 : 0, correct: correct.value ? 1 : 0, total: 1, chapterTitle: practiceScopes[1],
  items: [{ id: 'milestone', prompt: quizPrompt, options: choices, selected: selected.value, correct: 0, isCorrect: correct.value, explanation: passage }]
}))
const record = computed(() => ({
  practice: { title: attempt.value.chapterTitle, detail: attempt.value.score + ' 分' },
  wrong: correct.value ? null : { title: quizPrompt, detail: practiceScopes[1] }
})[tab.value])
const recordVisible = computed(() => {
  if (!record.value) return false
  const query = recordQuery.value.trim().toLowerCase()
  return [record.value.title, record.value.detail].some(value => value.toLowerCase().includes(query))
})

function open(next) {
  if (scenes[next].page === 'records' && scenes[next].tab !== tab.value) recordQuery.value = ''
  if (scenes[next].page !== scene.value.page) rehearsalScroll.value = 0
  screen.value = next
}

function trackRehearsalScroll(event) { rehearsalScroll.value = event.detail.scrollTop }

function confirmJoin() {
  open('enrolled')
}

function selectCourseTab(id) {
  if (screen.value === 'feedbackTab' && id === 'feedback') open('feedback')
}

function saveFeedback() {
  if (!feedbackDraft.value.trim()) return
  feedbackRecord.value = { kind: feedbackKinds[kindIndex.value], text: feedbackDraft.value.trim() }
  feedbackDraft.value = ''
  open('feedbackSaved')
}

function selectRecordTab(id) {
  if (screen.value === 'wrongTab' && id === 'wrong') open('reviewWrong')
}
</script>
