<template>
  <view v-if="active" class="learning-card detail-module study-stack review-panel">
    <view v-if="demo" class="memory-summary memory-top">
      <view class="review-hint">{{ mode === 'plan' ? '登录后可按学习记忆和练习记录制定计划。' : '正在使用演示讲义。登录后可查看个人课程和学习记忆。' }}</view>
      <button class="review-refresh demo-login" @tap="loginForReview">登录学生账号 ›</button>
    </view>
    <view v-else-if="memory && mode !== 'mistakes'" class="memory-summary">
      <view class="memory-top">
        <text class="review-title">{{ memory.data?.enabled ? '复习建议' : '学习记忆' }}</text>
        <button class="review-refresh" @tap="$emit('memory')">
          {{ memory.data?.enabled ? '管理记忆 ›' : memory.busy ? '正在读取…' : '记忆设置 ›' }}
        </button>
      </view>
      <view v-if="memory.error" class="study-error" role="alert">{{ memory.error }}</view>
      <template v-if="memory.data?.enabled">
        <view v-for="(reason, i) in memory.data.recommendations" :key="i" class="review-copy">{{ reason }}</view>
        <view v-if="!memory.data.recommendations.length" class="review-hint">添加目标或记录自测结果后，可在这里查看复习建议。</view>
        <button v-if="memory.suggestions.length" class="review-refresh" @tap="$emit('memory')">
          {{ memory.suggestions.length }} 条记忆建议待确认   ›
        </button>
      </template>
      <view v-else-if="memory.data" class="review-hint">开启后，助手能根据你的目标、时间和难点安排复习。</view>
    </view>
    <view class="review-modes review-tools" aria-label="复习方式">
      <button v-for="tool in tools" :key="tool.id" class="review-mode"
        :class="{ chosen: mode === tool.id }" :aria-pressed="mode === tool.id"
        @tap="choose(tool.id)">{{ tool.name }}</button>
    </view>
    <view v-if="mode !== 'mistakes' && !result?.notes && !question && !loginOnly" class="review-hint">{{ hint }}</view>
    <template v-if="mode === 'plan' && !demo">
      <view v-if="memory?.data?.enabled" class="review-hint">
        {{ planHint }}本次调整不会修改已保存的记忆。
      </view>
      <view class="time-budget">
        <view>天数 · 1–14
          <input v-model="days" aria-label="复习天数" class="study-field" type="number" maxlength="2" @input="reset" />
        </view>
        <view>每天分钟数 · 10–240
          <input v-model="minutes" aria-label="每日分钟数" class="study-field" type="number" maxlength="3" @input="reset" />
        </view>
      </view>
      <input v-model="goal" class="study-field" maxlength="100" placeholder="复习目标（选填）" aria-label="复习目标" @input="reset" />
    </template>
    <template v-else-if="mode === 'mistakes'">
      <view class="review-modes drill-tabs" aria-label="错题来源">
        <button class="review-mode" :class="{ chosen: quizBook }" :aria-pressed="quizBook"
          @tap="!quizBook && showMistakes(true)">自测错题</button>
        <button class="review-mode" :class="{ chosen: !quizBook }" :aria-pressed="!quizBook"
          @tap="quizBook && showMistakes(false)">课后辨析</button>
      </view>
      <template v-if="quizBook">
        <view class="review-hint">本机自测最多保留 50 道错题，答对移出，不计成绩。</view>
        <view v-if="stats && (stats.total || outcome)" class="drill-summary">
          <view class="drill-tally">
            <view class="tally-item">待练<text class="tally-value">{{ stats.total }}</text></view>
            <view class="tally-item">反复出错<text class="tally-value">{{ stats.repeated }}</text></view>
            <view class="tally-item">常见错因<text class="tally-value cause-name">{{ stats.topCause || '未标记' }}</text></view>
          </view>
          <button v-if="repeatedOnly || (stats.repeated && stats.repeated < stats.total)" class="review-refresh"
            :aria-pressed="repeatedOnly" :disabled="saving || opening || !!pending"
            @tap="showMistakes(true, 0, !repeatedOnly)">{{ repeatedOnly ? '查看全部错题' : '只练反复错题' }}</button>
        </view>
        <view v-if="quizIds.length && !outcome?.correct" class="memory-top drill-nav">
          <button class="review-refresh" :disabled="!quizIndex || saving || opening" @tap="showMistakes(true, quizIndex - 1)">上一题</button>
          <text class="review-hint">{{ repeatedOnly ? '反复错题' : '第' }} {{ quizIndex + 1 }} / {{ quizIds.length }} 题</text>
          <button class="review-refresh" :disabled="quizIndex + 1 >= quizIds.length || saving || opening" @tap="showMistakes(true, quizIndex + 1)">下一题</button>
          <button class="review-refresh" :disabled="saving || opening || !!pending" @tap="removeLocal">移除</button>
        </view>
      </template>
      <template v-else>
        <view class="review-hint">比较上次错选项和正确项。辨析不改成绩，正式订正请回课后练习。</view>
        <view v-if="result" class="memory-top">
          <text class="review-hint">第 {{ mistakeIndex + 1 }} / {{ mistakes.length }} 题</text>
          <button class="review-refresh" :disabled="opening" @tap="reset">返回选题</button>
        </view>
        <template v-else-if="mistakes.length">
          <StudySelect ref="mistakeSelect" label="错题" label-key="prompt"
            :options="mistakes" :value="mistakeIndex" @change="pickMistake" />
          <button v-if="!pending" class="review-refresh" @tap="loadMistakes">刷新错题列表</button>
        </template>
      </template>
    </template>
    <view v-else-if="question" class="linked-question">
      <view class="study-subtitle">{{ question.question }}</view>
      <button class="study-text-btn" @tap="fromMaterials">改用课程资料</button>
    </view>
    <template v-else-if="!loginOnly">
      <StudySelect v-if="chapters.length > 1" ref="chapterSelect" label="章节" :options="chapters"
        label-key="title" :value="chapterIndex" @change="pickChapter" />
      <StudySelect ref="materialSelect" label="资料" :options="materialOptions" label-key="name"
        :value="materialIndex" :disabled="materialsPending || !materials.length" @change="pickMaterial" />
      <view v-if="materialsPending" class="study-note">正在读取已发布资料…</view>
      <button v-else-if="materialsError" class="study-text-btn" @tap="$emit('retry')">读取资料失败，点击重试</button>
      <view v-else-if="!materials.length" class="study-note">所选范围暂无已发布资料</view>
    </template>
    <view v-if="pending" class="study-actions">
      <text class="study-note" role="status">正在{{ pending }}…</text>
      <button class="study-text-btn" @tap="reset">取消</button>
    </view>
    <button v-else-if="!loginOnly && !quizBook && !result?.notes && (mode !== 'mistakes' || (!result && !empty))"
      class="study-btn is-primary" :disabled="blocked || saving || opening" @tap="run">
      {{ mode === 'mistakes' && !mistakes.length ? '重新读取错题' : tool.action }}
    </button>
    <view v-if="error" role="alert" class="study-error">{{ error }}</view>
    <button v-if="quizBook && !pending && !empty && (!result || error)" class="study-text-btn"
      @tap="showMistakes(true, quizIndex)">重新核对</button>
    <view v-if="empty" class="study-note">{{ empty }}</view>
    <template v-if="mode === 'mistakes' && empty">
      <button v-if="quizBook && !repeatedOnly" class="study-btn is-primary" @tap="choose('quiz')">去做智能自测</button>
      <button v-else-if="!quizBook" class="study-btn is-primary" @tap="$emit('practice')">去课后练习</button>
    </template>
    <template v-if="result">
      <view v-if="result.notes" class="review-origin note-toolbar">
        <text class="origin-badge">{{ result.status === 'generated' ? 'AI 生成' : '资料摘录' }}</text>
        <text>{{ result.notes.length }} 个要点</text>
        <button v-if="result.notes.length > 1" class="review-refresh" @tap="toggleAll">
          {{ allExpanded ? '收起全部' : '展开全部' }}
        </button>
        <button class="review-refresh" :disabled="blocked || saving || opening" @tap="run">重新整理</button>
      </view>
      <view v-else-if="mode !== 'mistakes' && (result.status === 'generated' || result.status === 'extractive')" class="review-origin">
        <text class="origin-badge">{{ result.status === 'generated' ? 'AI 生成' : '资料摘录' }}</text>
        <text>{{ mode === 'quiz' && !submitted ? '提交后可核对出处' : '点击出处核对原文' }}</text>
      </view>
      <view v-if="result.partial" class="study-note">本次只覆盖部分资料，可缩小范围分次复习。</view>
      <template v-if="mode === 'notes'">
        <view v-for="(item, index) in result.notes" :key="index" class="note-section">
          <view v-if="item.group" class="review-chapter">{{ item.group }}</view>
          <view class="review-row note-row">
            <button class="note-heading" :aria-expanded="expanded[index]" @tap="expanded[index] = !expanded[index]">
              <text class="note-number">{{ index + 1 }}</text>
              <text class="review-title">{{ item.title }}</text>
              <view class="study-arrow" :class="{ unfolded: expanded[index] }" aria-hidden="true" />
            </button>
            <view v-if="expanded[index]" class="note-body">
              <view class="review-copy">{{ item.summary }}</view>
              <ReviewCitation :item="item" :show-quote="false" @open="openSource" />
            </view>
          </view>
        </view>
        <button v-if="!saved" class="study-btn is-primary" :disabled="saving || opening" @tap="save">
          {{ saving ? '正在核对出处…' : '确认保存到本机笔记' }}
        </button>
        <button v-if="saved" class="study-btn" @tap="readEntry(saved)">已存入本机个人笔记 · 查看笔记 ›</button>
      </template>
      <template v-else-if="mode === 'quiz'">
        <view v-if="submitted" class="quiz-score" role="status">答对 {{ score }} / {{ result.questions.length }} 题</view>
        <view v-if="quizNotice" class="review-hint" role="status">{{ quizNotice }}</view>
        <view v-for="(q, index) in result.questions" :key="index" class="review-row">
          <view class="review-title">{{ index + 1 }}. {{ q.prompt }}</view>
          <template v-if="submitted">
            <view v-for="(option, n) in q.options" :key="n" class="quiz-option"
              :class="{ right: n === q.correct, wrong: picks[index] === n && n !== q.correct }">
              <text class="option-value">{{ letters[n] }}. {{ option }}</text>
              <text v-if="n === q.correct" class="verdict">{{ picks[index] === n ? '✓ 答对了' : '正确答案' }}</text>
              <text v-else-if="picks[index] === n" class="verdict">我的答案</text>
            </view>
            <view class="review-copy">{{ q.explanation }}</view>
            <ReviewCitation :item="q" @open="openSource" />
            <view v-if="memory?.data?.enabled" class="quiz-memory">
              <text v-if="recorded[index]" class="review-hint">已记入学习记忆</text>
              <button v-else class="review-refresh" :disabled="memory.busy || saving || opening" @tap="recordQuiz(index)">
                {{ picks[index] === q.correct ? '记录本题已答对' : '将本题记为难点' }}
              </button>
            </view>
          </template>
          <template v-else>
            <button v-for="(option, n) in q.options" :key="n" class="quiz-option"
              :class="{ chosen: picks[index] === n }" :aria-pressed="picks[index] === n"
              @tap="picks[index] = n">{{ letters[n] }}. {{ option }}</button>
          </template>
        </view>
        <button v-if="!submitted" class="study-btn is-primary" :disabled="score === null" @tap="submitQuiz">提交自测，查看解析</button>
        <button v-else class="study-btn" :disabled="saving || opening" @tap="retryQuiz">重新作答</button>
      </template>
      <template v-else-if="mode === 'plan'">
        <view class="plan-overview">
          <view class="review-title">{{ result.days.length }} 天复习计划 · 每天 {{ minutes }} 分钟</view>
          <view class="review-copy">{{ result.advice }}</view>
        </view>
        <view v-for="day in result.days" :key="day.day" class="review-row">
          <text class="day-label">第 {{ day.day }} 天</text>
          <view v-for="(task, i) in day.tasks" :key="i" class="plan-task">
            <view class="task-header"><text class="review-title">{{ task.title }}</text><text class="task-time">{{ task.minutes }} 分钟</text></view>
            <view class="review-copy">{{ task.reason }}</view>
          </view>
        </view>
      </template>
      <template v-else-if="mode === 'mistakes'">
        <MistakeDrill :entry="result" :outcome="outcome" :busy="saving || opening" :cause="drillCause" :count="wrongCount"
          @check="checkDrill" @cause="markCause" @open="openSource" />
        <template v-if="quizBook && outcome">
          <view v-if="memory?.data?.enabled && !outcome.skipped">
            <text v-if="recorded[0]" class="review-hint">已记入学习记忆</text>
            <button v-else class="review-refresh" :disabled="memory.busy || saving || opening" @tap="recordQuiz(0)">
              {{ outcome.correct ? '记录本题已答对' : '将本题记为难点' }}
            </button>
            <view v-if="memory.error" class="study-error" role="alert">{{ memory.error }}</view>
          </view>
          <button v-if="!outcome.correct" class="study-btn is-primary" :disabled="saving || opening"
            @tap="showMistakes(true, quizIndex)">再试一次</button>
          <button v-else class="study-btn is-primary" :disabled="saving || opening" @tap="continueDrill">
            {{ hasMore ? '继续下一题' : '完成精练' }}
          </button>
        </template>
        <template v-if="!quizBook && outcome">
          <button v-if="mistakes.length > 1" class="study-btn is-primary" @tap="nextContrast">辨析下一题</button>
          <button class="study-btn" @tap="$emit('practice')">去课后练习</button>
        </template>
      </template>
    </template>
  </view>
</template>

<script setup>
import { computed, inject, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { memoryKey, planDefaults, quizMemoryFields } from '../api/memory.js'
import StudySelect from './StudySelect.vue'
import ReviewCitation from './ReviewCitation.vue'
import MistakeDrill from './MistakeDrill.vue'
import { planOptions, requestReview, reviewNoteDraft, saveReviewNotes, scoreQuiz, verifyReviewSources } from '../api/review.js'
import { gradeRecall, loadQuizMistake, quizMistakeIds, quizMistakeStats, removeQuizMistake,
  saveQuizAttempts, setQuizCause } from '../api/quiz-mistakes.js'
import { studySource } from '../api/study.js'
import { navigate, readEntry, tell } from '../utils/study-ui.js'
import { reviewLoginUrl } from '../utils/review-route.js'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  session: { type: Object, required: true }, course: { type: Object, required: true },
  chapters: { type: Array, required: true }, chapterIndex: Number,
  materials: { type: Array, required: true }, materialsPending: Boolean, materialsError: String,
  initialQuestion: Object, initialTool: String, active: { type: Boolean, default: true }
})
const emit = defineEmits(['chapter', 'retry', 'saved', 'memory', 'practice', 'tool'])
const demo = computed(() => props.session.mode === 'demo')
const memory = inject(memoryKey, null)
const tools = [
  { id: 'notes', name: '复习笔记', action: '整理笔记', hint: '按章节梳理提纲，点开要点查看摘要和原文。整份笔记可保存到本机。' },
  { id: 'quiz', name: '自测', action: '生成自测题', hint: '优先考查概念和方法。答错的题自动保存到「错题精练 → 自测错题」，不计成绩。学习记忆需另行确认。' },
  { id: 'mistakes', name: '错题精练', action: '开始辨析' },
  { id: 'plan', name: '计划', action: '制定复习计划', hint: '结合个人学习情况，按每天可用的时间安排复习任务。' }
]
const letters = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'
const mode = ref('notes')
const loginOnly = computed(() => demo.value && mode.value === 'plan')
function loginForReview() {
  navigate(reviewLoginUrl(props.course.id, mode.value))
}
const tool = computed(() => tools.find(item => item.id === mode.value))
const hint = computed(() => demo.value && mode.value === 'quiz'
  ? '根据内置讲义出题。答错的题保存在本机演示区，进入「错题精练」即可重练。'
  : tool.value.hint)
const chapterSelect = ref(null)
const materialSelect = ref(null)
const mistakeSelect = ref(null)
const question = shallowRef(null)
const materialIndex = ref(0)
const materialOptions = computed(() => [{ name: demo.value ? '全部演示讲义' : '全部已发布资料' }, ...props.materials])
const mistakes = shallowRef([])
const mistakeIndex = ref(0)
const quizIds = shallowRef([])
const quizIndex = ref(0)
const quizBook = ref(false)
const stats = shallowRef(null)
const repeatedOnly = ref(false)
const hasMore = computed(() => (repeatedOnly.value ? stats.value?.repeated : stats.value?.total) > 0)
const outcome = shallowRef(null)
const drillCause = ref('')
const wrongCount = ref(0)
const quizNotice = ref('')
const days = ref('7')
const minutes = ref('30')
const goal = ref('')
const planHint = computed(() => {
  const data = memory?.data
  const exam = data?.examDate ? '考试日期 ' + data.examDate + '，计划最长 14 天。' : ''
  return exam
})
const pending = ref('')
const error = ref('')
const empty = ref('')
const opening = ref(false)
const saving = ref(false)
const saved = shallowRef(null)
const result = shallowRef(null)
const expanded = ref([])
const allExpanded = computed(() => expanded.value.every(Boolean))
const picks = ref([])
const submitted = ref(false)
const recorded = ref([])
const score = computed(() => scoreQuiz(result.value?.questions || [], picks.value))
const blocked = computed(() => !question.value && ['notes', 'quiz'].includes(mode.value) &&
  (props.materialsPending || !!props.materialsError || !props.materials.length))
let sequence = 0
let task
let suspended

watch(() => memory?.data, (data, previous) => {
  const next = planDefaults(data)
  const prior = planDefaults(previous)
  // A late initial read must not overwrite a budget the student just entered.
  for (const [key, field] of Object.entries({ days, minutes, goal })) {
    if (!data?.enabled || field.value === prior[key]) field.value = next[key]
  }
  if (mode.value === 'plan' && (pending.value || result.value)) reset()
  if (!data?.enabled) recorded.value = []
}, { immediate: true })

async function recordQuiz(index) {
  const q = quizBook.value ? result.value?.quiz : result.value?.questions?.[index]
  const answered = quizBook.value ? outcome.value && !outcome.value.skipped : submitted.value
  if (!memory?.data?.enabled || !answered || !q || recorded.value[index] ||
      saving.value || opening.value || memory.busy) return
  const id = sequence
  const chapterId = quizBook.value ? q.source.chapterId : props.chapters[props.chapterIndex]?.id
  const correct = quizBook.value ? outcome.value.correct : q.correct === picks.value[index]
  saving.value = true
  try {
    const fields = quizMemoryFields(q, correct, chapterId)
    await verifyReviewSources(props.session, props.course, { questions: [q] })
    if (id !== sequence || !memory.data?.enabled) return
    const ok = await memory.run('quiz', fields)
    if (id === sequence && ok) {
      recorded.value[index] = true
      tell('已记入学习记忆')
    }
  } catch (cause) {
    if (id === sequence) sourceError(cause)
  } finally {
    if (id === sequence) saving.value = false
  }
}

function submitQuiz() {
  if (submitted.value || score.value === null || !props.active) return
  const questions = result.value.questions
  try {
    const corrected = saveQuizAttempts(props.session, props.course, questions, picks.value)
    const wrong = questions.length - score.value
    quizNotice.value = [
      wrong ? wrong + ' 道错题已保存到「错题精练 → 自测错题」。' : '',
      corrected ? corrected + ' 道已订正，从本机自测错题中移除。' : ''
    ].join('')
  } catch (cause) {
    if (cause.code === 401) {
      reset()
      error.value = cause.message
      return
    }
    error.value = cause.message
  }
  submitted.value = true
}

function retryQuiz() {
  error.value = ''
  quizNotice.value = ''
  recorded.value = []
  picks.value = []
  submitted.value = false
}

function toggleAll() {
  expanded.value = Array(result.value.notes.length).fill(!allExpanded.value)
}

function reset() {
  suspended = null
  sequence++
  task?.abort?.()
  task = null
  pending.value = error.value = empty.value = ''
  saving.value = opening.value = false
  result.value = saved.value = null
  outcome.value = null
  drillCause.value = ''
  wrongCount.value = 0
  expanded.value = []
  retryQuiz()
}

function choose(next) {
  if (mode.value === next) return
  reset()
  quizBook.value = false
  mode.value = next
  question.value = null
  if (next === 'mistakes') void showMistakes(true, 0, false)
}

async function showMistakes(local, index = 0, filter = repeatedOnly.value) {
  reset()
  const id = sequence
  quizBook.value = local
  repeatedOnly.value = local && filter
  stats.value = null
  quizIds.value = []
  if (!local) return loadMistakes()
  try {
    stats.value = quizMistakeStats(props.session, props.course)
    if (!stats.value.total) repeatedOnly.value = false
    const ids = quizMistakeIds(props.session, props.course, { repeatedOnly: repeatedOnly.value })
    if (!ids.length) {
      empty.value = repeatedOnly.value ? '反复出错的题都已订正。' : '暂无本机自测错题。提交自测后，答错的题会出现在这里。'
      return
    }
    quizIds.value = ids
    quizIndex.value = Math.max(0, Math.min(index, ids.length - 1))
    pending.value = '核对自测题出处'
    const q = await loadQuizMistake(props.session, props.course, ids[quizIndex.value])
    if (id !== sequence || !props.active) return
    drillCause.value = q.cause
    wrongCount.value = q.wrongCount
    result.value = {
      quiz: q, prompt: q.prompt, selected: q.options[q.selected], correct: q.options[q.correct],
      analysis: q.explanation, quote: q.quote, source: q.source
    }
  } catch (cause) {
    if (id === sequence) error.value = [401, 403, 404, 409, 410].includes(cause.code)
      ? '资料已变化或不可访问，已隐藏本题内容。' : cause.message
  } finally {
    if (id === sequence) pending.value = ''
  }
}

function removeLocal() {
  const id = sequence
  const entry = quizIds.value[quizIndex.value]
  uni.showModal({
    title: '移除这道自测错题？', content: '仅从本机自测错题中移除，不影响学习记忆和正式练习。', confirmText: '移除',
    success({ confirm }) {
      if (!confirm || id !== sequence || !props.active) return
      try {
        removeQuizMistake(props.session, props.course, entry)
        void showMistakes(true, quizIndex.value)
      } catch (cause) { error.value = cause.message }
    }
  })
}

async function checkDrill(answer) {
  if (!props.active || !result.value || outcome.value || saving.value || opening.value) return
  // The contrast round only compares the two options already returned by the review API.
  if (!quizBook.value) {
    outcome.value = answer
    return
  }
  const id = sequence
  const key = quizIds.value[quizIndex.value]
  saving.value = true
  error.value = ''
  try {
    const current = await loadQuizMistake(props.session, props.course, key)
    if (id !== sequence || !props.active) return
    drillCause.value = current.cause
    wrongCount.value = answer.skipped ? current.wrongCount : gradeRecall(props.session, props.course, key, answer.correct)
    outcome.value = answer
    stats.value = quizMistakeStats(props.session, props.course)
  } catch (cause) {
    if (id !== sequence) return
    if ([401, 403, 404, 409, 410].includes(cause.code)) {
      reset()
      error.value = '资料已变化或不可访问，已隐藏本题内容。'
    } else error.value = cause.message
  } finally {
    if (id === sequence) saving.value = false
  }
}

function markCause(cause) {
  if (!props.active || !result.value?.quiz || !outcome.value || outcome.value.correct || saving.value || opening.value) return
  error.value = ''
  try {
    drillCause.value = setQuizCause(props.session, props.course, quizIds.value[quizIndex.value], cause)
    stats.value = quizMistakeStats(props.session, props.course)
  } catch (failure) { error.value = failure.message }
}

function continueDrill() {
  if (!outcome.value?.correct || saving.value || opening.value) return
  // Removing the current question moves the following question into its slot.
  const next = quizIndex.value + 1 < quizIds.value.length ? quizIndex.value : 0
  void showMistakes(true, next)
}

function nextContrast() {
  if (pending.value || opening.value || !mistakes.value.length) return
  mistakeIndex.value = (mistakeIndex.value + 1) % mistakes.value.length
  void run()
}

function pickChapter(event) {
  reset()
  materialIndex.value = 0
  emit('chapter', event)
}

function pickMaterial(event) {
  reset()
  materialIndex.value = event.detail.value
}

function pickMistake(event) {
  reset()
  mistakeIndex.value = event.detail.value
}

function fromMaterials() {
  reset()
  question.value = null
}

function loadMistakes() {
  mistakes.value = []
  mistakeIndex.value = 0
  return run()
}

function options(action) {
  if (action === 'plan') return {
    ...planOptions(days.value, minutes.value, goal.value),
    ...(memory?.data?.enabled ? { useMemory: true } : {})
  }
  if (action === 'mistakes') return {}
  if (action === 'mistake') return { key: mistakes.value[mistakeIndex.value].key }
  if (question.value) return { questionId: question.value.id }
  const chapterId = props.chapters[props.chapterIndex]?.id
  const materialId = materialOptions.value[materialIndex.value]?.id
  return { ...(chapterId != null ? { chapterId: demo.value ? chapterId : Number(chapterId) } : {}), ...(materialId ? { materialId } : {}) }
}

async function run() {
  if (!props.active || pending.value || loginOnly.value || blocked.value || saving.value || opening.value) return
  reset()
  const id = sequence
  let action = mode.value
  if (action === 'mistakes' && mistakes.value.length) action = 'mistake'
  if (action === 'notes' && !question.value) action = 'outline'
  pending.value = action === 'mistakes' ? '读取错题' : tool.value.action
  try {
    const data = await requestReview(props.session, props.course, action, options(action), value => { task = value })
    if (id !== sequence) return
    if (action === 'mistakes') {
      mistakes.value = data.items || []
      if (!mistakes.value.length) empty.value = '这门课暂无课后练习错题。'
    } else if (action !== 'mistake' && data.status === 'no_evidence') {
      empty.value = action === 'quiz'
        ? '所选范围没有适合出题的知识点，请选择包含概念、方法或例题的讲义。'
        : data.advice || '没有足够的资料依据，可尝试其他范围。'
    } else if (mode.value === 'notes') {
      const scope = (materialIndex.value && materialOptions.value[materialIndex.value]?.name) ||
        (props.chapterIndex && props.chapters[props.chapterIndex]?.title) || props.course.name
      result.value = reviewNoteDraft(data, scope)
      expanded.value = result.value.notes.map((_, index) => index === 0)
    } else result.value = data
  } catch (cause) {
    if (id !== sequence) return
    if (cause.code === 409 || (cause.code === 404 && action === 'mistake')) {
      if (action === 'mistake') mistakes.value = []
      else emit('retry')
      error.value = '学习记录或资料已变化，请重新获取。'
    } else error.value = cause.message
  } finally {
    if (id === sequence) {
      pending.value = ''
      task = null
    }
  }
}

async function openSource(source) {
  if (opening.value || saving.value) return
  const id = sequence
  opening.value = true
  try {
    const fresh = await studySource(props.session, props.course, source.chunkId, source)
    if (id === sequence) readEntry({
      origin: props.session.mode, id: fresh.materialId, courseId: fresh.courseId, version: fresh.version
    }, fresh.chunkId)
  } catch (cause) {
    if (id === sequence) sourceError(cause)
  } finally {
    if (id === sequence) opening.value = false
  }
}

function sourceError(cause) {
  if ([401, 403, 404, 409, 410].includes(cause.code)) {
    reset()
    emit('retry')
    error.value = '引用已失效，请重新获取。'
  } else tell(cause)
}

async function save() {
  if (saving.value || saved.value || opening.value || !result.value?.notes) return
  const id = sequence
  saving.value = true
  try {
    const entry = await saveReviewNotes(props.session, props.course, result.value, () => id === sequence)
    if (id !== sequence || !entry) return
    saved.value = entry
    emit('saved')
    tell('已保存到本机笔记')
  } catch (cause) {
    if (id === sequence) sourceError(cause)
  } finally {
    if (id === sequence) saving.value = false
  }
}

// Keep the draft in this page instance only. Never show cached answers before
// every source has been rechecked after returning from the document reader.
function suspend() {
  const data = result.value
  const snapshot = data && (data.notes || data.questions || data.source) ? {
    data, session: props.session, courseId: props.course.id, saved: saved.value, picks: picks.value, recorded: recorded.value,
    submitted: submitted.value, notice: quizNotice.value, expanded: expanded.value,
    mistakeKey: mode.value === 'mistakes' && !quizBook.value ? mistakes.value[mistakeIndex.value]?.key : null,
    contrast: !quizBook.value ? outcome.value : null
  } : null
  reset()
  mistakes.value = []
  mistakeIndex.value = 0
  suspended = snapshot
}

async function resume() {
  const previous = suspended
  suspended = null
  if (quizBook.value) return showMistakes(true, quizIndex.value)
  if (mode.value === 'mistakes' && !previous) return loadMistakes()
  if (!previous || previous.session.token !== props.session.token || previous.session.owner !== props.session.owner ||
      String(previous.courseId) !== String(props.course.id)) return
  const id = sequence
  pending.value = '重新核对出处'
  try {
    if (previous.mistakeKey) {
      const current = await requestReview(props.session, props.course, 'mistakes', {}, value => { task = value })
      if (id !== sequence) return
      mistakes.value = current.items || []
      const index = mistakes.value.findIndex(item => item.key === previous.mistakeKey)
      if (index < 0) throw new Error('错题记录已变化，请重新选择。')
      mistakeIndex.value = index
    }
    await verifyReviewSources(props.session, props.course, previous.data)
    if (id !== sequence || !props.active) return
    result.value = previous.data
    outcome.value = previous.contrast
    expanded.value = previous.expanded
    saved.value = previous.saved
    picks.value = previous.picks
    recorded.value = previous.recorded
    submitted.value = previous.submitted
    quizNotice.value = previous.notice
  } catch (cause) {
    if (id === sequence) error.value = [401, 403, 404, 409].includes(cause.code)
      ? '资料已变化或不可访问，请重新获取。' : cause.message
  } finally {
    if (id === sequence) {
      pending.value = ''
      task = null
    }
  }
}

function back() {
  for (const control of [chapterSelect.value, materialSelect.value, mistakeSelect.value]) {
    if (control?.isOpen()) { control.close(); return true }
  }
  return false
}

defineExpose({ back })
if (!props.initialQuestion && tools.some(item => item.id === props.initialTool)) choose(props.initialTool)
watch(mode, tool => emit('tool', tool))
watch(() => props.initialQuestion, item => {
  if (!item) return
  reset()
  quizBook.value = false
  mode.value = 'notes'
  question.value = item
  void run()
}, { immediate: true })
watch(() => props.active, active => {
  if (!active) suspend()
  else void resume()
})
watch([() => props.session.token, () => props.session.owner, () => props.course.id], () => {
  reset()
  question.value = null
  mistakes.value = []
  quizBook.value = mode.value === 'mistakes'
  quizIds.value = []
  stats.value = null
  repeatedOnly.value = false
  quizIndex.value = mistakeIndex.value = materialIndex.value = 0
  if (quizBook.value && props.active) void showMistakes(true)
})
watch(() => props.materials, (next, previous) => {
  if (!materialIndex.value) return
  const selected = previous[materialIndex.value - 1]
  materialIndex.value = next.findIndex(item => item.id === selected?.id && item.version === selected.version) + 1
  if (!materialIndex.value && !question.value && ['notes', 'quiz'].includes(mode.value) && !error.value) {
    reset()
    error.value = '所选资料已变化，请重新选择。'
  }
})
onBeforeUnmount(reset)
</script>

<style scoped>
.review-panel { overflow-wrap: anywhere; }
.memory-summary { padding: 10px 13px; border-radius: 12px; background: #f5f3ec; }
.memory-top { display: flex; align-items: center; gap: 8px; }
.memory-summary .review-copy { font-size: 13px; margin-top: 4px; line-height: 1.6; }
.quiz-memory { margin-top: 8px; padding-top: 4px; border-top: 1px solid #e5eaf0; }
.review-modes, .time-budget { display: flex; align-items: center; gap: 6px; }
.review-mode, .quiz-option {
  box-sizing: border-box; margin: 0; border: 1px solid #d4d9df; border-radius: 9px;
  background: #fff; color: #22272e; font-size: 14px; line-height: 1.5;
}
.review-mode::after, .quiz-option::after, .review-refresh::after { border: 0; }
.review-mode { flex: 1; padding: 9px 0; font-weight: 600; }
.review-tools .review-mode:first-child, .review-tools .review-mode:nth-child(3) { flex: 1.45; }
.review-mode.chosen { color: #fff; background: #282623; border-color: #282623; }
.review-refresh { margin: 0 0 0 auto; padding: 5px 0; color: #373f48; background: transparent; font-size: 14px; line-height: 1.5; }
.review-refresh[disabled] { color: #939aa3; }
.demo-login { flex: none; font-size: 13px; font-weight: 600; }
.memory-top .review-refresh:first-child { margin-left: 0; }
.review-hint, .review-origin { color: #49515a; font-size: 13px; line-height: 1.6; }
.review-origin { display: flex; align-items: center; gap: 8px; margin-top: 5px; }
.origin-badge, .task-time, .day-label { padding: 3px 8px; font-size: 12px; font-weight: 650; border-radius: 6px; color: #343d47; background: #e5eaf0; }
.review-row, .plan-overview { padding: 15px 13px; background: rgba(255,255,255,.89); border: 1px solid rgba(22,21,19,.08); border-radius: 12px; }
.review-title, .quiz-score { font-size: 15px; font-weight: 650; color: var(--campus-ink); line-height: 1.65; }
.review-copy { margin-top: 7px; color: #303841; font-size: 14px; line-height: 1.75; white-space: pre-line; }
.quiz-score { font-size: 17px; }
.quiz-option { display: flex; align-items: center; gap: 8px; width: 100%; padding: 10px 11px; margin: 9px 0; white-space: normal; text-align: left; overflow-wrap: anywhere; }
.quiz-option.chosen { border-color: #373f48; background: #eceff3; font-weight: 650; }
.quiz-option.right { color: #125c45; border-color: #79b6a2; background: #e9f6f0; }
.quiz-option.wrong { color: #8e3525; border-color: #dca093; background: #fff1ed; }
.option-value { flex: 1; min-width: 0; }
.verdict { flex: none; font-weight: 700; font-size: 13px; }
.drill-tabs { background: #efeee9; padding: 4px; border-radius: 10px; }
.drill-tabs .review-mode { padding: 7px 0; border: none; color: #686661; background: transparent; font-size: 13px; }
.drill-tabs .review-mode.chosen { background: #fff; color: #242320; box-shadow: 0 1px 3px #16151314; }
.drill-summary { padding: 12px; background: #f6f4ed; border-radius: 10px; }
.drill-tally { display: flex; align-items: stretch; }
.tally-item { flex: 1; text-align: center; font-size: 12px; color: #636058; }
.tally-item + .tally-item { border-left: 1px solid #dedad0; }
.tally-value { display: block; margin-top: 4px; font-size: 21px; font-weight: 650; line-height: 26px; color: #292721; }
.cause-name { font-size: 14px; }
.drill-summary .review-refresh { font-size: 13px; padding-bottom: 0; margin: 7px auto 0; text-decoration: underline; }
.drill-nav { justify-content: space-between; }
.drill-nav .review-refresh { margin: 0; font-size: 13px; }
.time-budget > view { flex: 1; min-width: 0; font-size: 13px; }
.time-budget .study-field { margin-top: 4px; }
.note-toolbar { flex-wrap: wrap; gap: 4px 10px; }
.note-toolbar .review-refresh { font-size: 13px; }
.note-toolbar .review-refresh + .review-refresh { margin-left: 0; }
.review-chapter { margin: 5px 0 7px; color: #565e68; font-size: 13px; font-weight: 600; }
.note-row { padding: 0; }
.note-heading {
  display: flex; align-items: center; gap: 10px; min-height: 46px; margin: 0; padding: 10px 15px 10px 12px;
  background: transparent; text-align: left; white-space: normal; line-height: 1.5;
}
.note-heading::after { border: none; }
.note-heading .review-title { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.note-number { min-width: 1.3em; font-size: 13px; color: var(--campus-muted); font-weight: 600; text-align: center; }
.note-heading .study-arrow { transform: rotate(135deg); }
.note-heading .study-arrow.unfolded { transform: rotate(-45deg); }
.note-body { padding: 0 13px 13px; }
.note-body .review-copy { margin-top: 0; }
.task-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 7px; }
.task-time { flex: none; }
.day-label { background: #302f2d; color: #fff; }
.plan-task { margin-top: 12px; }
.plan-task + .plan-task { padding-top: 11px; border-top: 1px solid #e5eaf0; }
.linked-question { padding: 10px; border-radius: 10px; background: var(--campus-warm); }
</style>
