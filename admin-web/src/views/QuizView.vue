<script setup>
import { ElDialog } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { listChapters } from '../api/courses.js'
import { deleteQuestion, listPracticeAttempts, listQuestions, saveQuestion } from '../api/practice.js'
import PageHead from '../components/PageHead.vue'
import { useCourseLoader } from '../composables/courseLoader.js'
import { formatWhen } from '../learning.js'
import { getToken } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { toast } from '../utils/toast.js'

const router = useRouter()
const { visibleCourses, selectedId, loading: coursesLoading, error: coursesError, load } = useCourseLoader(router)
const rows = ref([])
const allQuestions = ref(false)
const allAttempts = ref(false)
const attempts = ref([])
const listError = ref('')
const listing = ref(false)
const editing = ref(false)
const saving = ref(false)
const busy = ref(false)
const deleteRow = ref(null)
const attempt = ref(null)
const form = ref(emptyForm())
const chapters = ref([])
const chaptersError = ref('')
const typeText = { single: '单选', boolean: '判断' }
let listRequest
onBeforeUnmount(() => {
  listRequest?.abort()
  listRequest = undefined
})

function emptyForm(courseId = '') {
  return {
    id: '',
    courseId,
    chapterId: '',
    type: 'single',
    prompt: '',
    options: ['', '', ''],
    correct: 0,
    explanation: '',
  }
}

watch([visibleCourses, coursesLoading], () => {
  allQuestions.value = false
  allAttempts.value = false
  rows.value = []
  attempts.value = []
  if (coursesLoading.value) listRequest?.abort()
  else refresh()
}, { deep: true, immediate: true })

onMounted(load)

watch([editing, () => form.value.courseId], ([open], [wasOpen], onCleanup) => {
  if (!open) return
  if (wasOpen) form.value.chapterId = ''
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loadChapters(controller.signal)
})

watch(() => form.value.type, (type) => {
  if (!editing.value || type !== 'boolean') return
  const next = form.value.options.slice(0, 2)
  while (next.length < 2) next.push('')
  if (!next[0].trim()) next[0] = '正确'
  if (!next[1].trim()) next[1] = '错误'
  form.value.options = next
  if (form.value.correct > 1) form.value.correct = 0
})

const answerText = computed(() => (row) => {
  const options = row.content?.options || []
  const index = row.content?.correct
  return options[index] || '—'
})

async function refresh() {
  const token = getToken()
  const courses = visibleCourses.value
  if (!token || coursesLoading.value) return
  listRequest?.abort()
  const request = new AbortController()
  listRequest = request
  if (courses.length === 0) {
    rows.value = []
    attempts.value = []
    listError.value = ''
    listing.value = false
    return
  }
  listing.value = true
  listError.value = ''
  try {
    const failures = []
    const groups = await Promise.all(courses.map(async (course) => {
      try {
        const [questions, practice] = await Promise.all([
          listQuestions(token, course.id, request.signal),
          listPracticeAttempts(token, course.id, request.signal),
        ])
        const questionRows = (Array.isArray(questions.data) ? questions.data : []).map((item) => ({
          ...item,
          courseId: course.id,
          courseName: course.name,
        }))
        const attemptRows = (Array.isArray(practice.data) ? practice.data : []).map((item) => ({
          ...item,
          courseName: item.courseName || course.name,
        }))
        return { questionRows, attemptRows }
      } catch (error) {
        if (error.code === 401 || error.name === 'AbortError') throw error
        failures.push(error.message || '题库加载失败')
        return null
      }
    }))
    if (listRequest !== request || token !== getToken()) return
    const loaded = groups.filter(Boolean)
    rows.value = loaded.flatMap((group) => group.questionRows)
    attempts.value = loaded.flatMap((group) => group.attemptRows)
    listError.value = failures[0] || ''
  } catch (error) {
    if (listRequest !== request || token !== getToken()) return
    if (error.name === 'AbortError') return
    if (await redirectIfUnauthorized(error, router, token)) return
    rows.value = []
    attempts.value = []
    listError.value = error.message || '题库加载失败'
  } finally {
    if (listRequest === request) {
      listRequest = undefined
      listing.value = false
    }
  }
}

async function loadChapters(signal) {
  const courseId = form.value.courseId
  chapters.value = []
  chaptersError.value = ''
  if (!courseId) return
  try {
    const result = await listChapters(getToken(), courseId, signal)
    if (signal.aborted || form.value.courseId !== courseId) return
    chapters.value = Array.isArray(result.data) ? result.data : []
  } catch (error) {
    if (signal.aborted || form.value.courseId !== courseId) return
    chaptersError.value = error.message || '章节读取失败'
  }
}

function openQuestion(row) {
  if (row) {
    form.value = {
      id: row.id,
      courseId: String(row.courseId),
      chapterId: row.chapterId == null ? '' : String(row.chapterId),
      type: row.content?.type === 'boolean' ? 'boolean' : 'single',
      prompt: row.content?.prompt || '',
      options: [...(row.content?.options || ['', ''])],
      correct: Number.isInteger(row.content?.correct) ? row.content.correct : 0,
      explanation: row.content?.explanation || '',
    }
  } else {
    const courseId = selectedId.value !== 'all'
      ? selectedId.value
      : (visibleCourses.value[0] ? String(visibleCourses.value[0].id) : '')
    form.value = emptyForm(courseId)
  }
  editing.value = true
}

function addOption() {
  if (form.value.type === 'boolean' || form.value.options.length >= 10) return
  form.value.options.push('')
}

function removeOption(index) {
  if (form.value.options.length <= 2) return
  form.value.options.splice(index, 1)
  if (form.value.correct === index) form.value.correct = 0
  else if (form.value.correct > index) form.value.correct -= 1
}

function questionPayload() {
  const prompt = form.value.prompt.trim()
  const options = form.value.options.map((item) => item.trim())
  if (!form.value.courseId) return '请先选择课程'
  if (prompt.length === 0 || prompt.length > 2000) return '请填写 2000 字以内的题干'
  if (form.value.type === 'boolean' && options.length !== 2) return '判断题须有两个选项'
  if (options.length < 2 || options.length > 10) return '请填写 2 至 10 个选项'
  if (options.some((item) => item.length === 0 || item.length > 500)) return '每个选项须为 1 至 500 字'
  if (new Set(options).size !== options.length) return '选项不能重复'
  if (!Number.isInteger(form.value.correct) || form.value.correct < 0 || form.value.correct >= options.length) {
    return '请选择正确答案'
  }
  const explanation = form.value.explanation.trim()
  if (explanation.length > 2000) return '解析最多 2000 字'
  const payload = {
    type: form.value.type,
    prompt,
    options,
    correct: form.value.correct,
    explanation,
  }
  if (form.value.chapterId) payload.chapterId = Number(form.value.chapterId)
  return payload
}

async function save() {
  const payload = questionPayload()
  if (typeof payload === 'string') {
    toast(payload)
    return
  }
  const token = getToken()
  const courseId = form.value.courseId
  const id = form.value.id
  saving.value = true
  try {
    await saveQuestion(token, courseId, id || null, payload)
    editing.value = false
    toast(id ? '题目已更新' : '题目已写入题库')
    await refresh()
  } catch (error) {
    if (await redirectIfUnauthorized(error, router, token)) return
    toast(error.message || '题目保存失败')
  } finally {
    saving.value = false
  }
}

async function run(action) {
  if (busy.value) return
  const token = getToken()
  busy.value = true
  try {
    await action(token)
    await refresh()
  } catch (error) {
    if (await redirectIfUnauthorized(error, router, token)) return
    toast(error.message || '操作失败')
  } finally {
    busy.value = false
  }
}

async function confirmDelete() {
  const row = deleteRow.value
  if (!row) return
  await run((token) => deleteQuestion(token, row.courseId, row.id))
  if (deleteRow.value === row) deleteRow.value = null
}

function optionText(item, index) {
  return item.options?.[index] ?? '—'
}
</script>

<template>
  <div class="desk-page">
    <PageHead title="题库维护" en="Questions" description="维护单选题和判断题。学生取题后按当时的题目判分，之后改题不影响已发出的练习。">
      <el-button type="primary" @click="openQuestion()">新增题目</el-button>
    </PageHead>
    <p v-if="coursesLoading || listing" class="foot">正在读取题库…</p>
    <div v-else-if="coursesError || listError" class="foot">
      <p class="error" role="alert">{{ coursesError || listError }}</p>
      <el-button class="btn-ghost" @click="coursesError ? load({ force: true }) : refresh()">重新加载</el-button>
    </div>
    <component v-for="full in [false, true]" :key="full" :is="full ? ElDialog : 'div'"
        v-bind="full ? { modelValue: allQuestions, title: '全部题目', width: 'min(1100px, 94vw)', class: 'glass-dialog', alignCenter: true, appendToBody: true, destroyOnClose: true } : {}"
        @update:model-value="allQuestions = $event">
        <div v-if="!full || allQuestions" :class="{ 'quiz-full-list': full }">
          <div class="sheet">
      <table class="data quiz-table">
        <colgroup>
          <col><col style="width: 68px"><col style="width: 17%"><col style="width: 21%">
          <col style="width: 10%"><col style="width: 160px">
        </colgroup>
        <thead>
          <tr><th>题目</th><th>题型</th><th>课程</th><th>章节</th><th>答案</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-if="!coursesLoading && !coursesError && !listing && !listError && rows.length === 0"><td colspan="6">这门课还没有题目。</td></tr>
          <tr v-for="row in (full ? rows : rows.slice(0, 3))" :key="`${row.courseId}-${row.id}`">
            <td class="clip" :title="row.content?.prompt">{{ row.content?.prompt }}</td>
            <td>{{ typeText[row.content?.type] || row.content?.type }}</td>
            <td class="clip" :title="row.courseName">{{ row.courseName }}</td>
            <td class="clip" :title="row.chapterTitle">{{ row.chapterTitle || '不限章节' }}</td>
            <td class="clip" :title="answerText(row)">{{ answerText(row) }}</td>
            <td>
              <button class="link" type="button" :disabled="busy" @click="openQuestion(row)">编辑</button>
              <button class="link" type="button" :disabled="busy" @click="deleteRow = row">删除</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
        </div>
      </component>

    <div v-if="rows.length > 3" class="quiz-show-all"><el-button class="btn-ghost" @click="allQuestions = true">显示全部题目（{{ rows.length }}）</el-button></div>
    <section class="block">
      <h3>学生作答</h3>
      <component v-for="full in [false, true]" :key="full" :is="full ? ElDialog : 'div'"
        v-bind="full ? { modelValue: allAttempts, title: '全部作答', width: 'min(1100px, 94vw)', class: 'glass-dialog', alignCenter: true, appendToBody: true, destroyOnClose: true } : {}"
        @update:model-value="allAttempts = $event">
        <div v-if="!full || allAttempts" :class="{ 'quiz-full-list': full }">
          <div class="sheet">
        <table class="data quiz-table">
          <colgroup>
            <col style="width: 110px"><col style="width: 16%"><col>
            <col style="width: 48px"><col style="width: 64px">
            <col style="width: 108px"><col style="width: 84px">
          </colgroup>
          <thead>
            <tr><th>学生</th><th>课程</th><th>章节</th><th>成绩</th><th>对题</th><th>时间</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-if="!coursesLoading && !coursesError && !listing && !listError && attempts.length === 0"><td colspan="7">还没有学生提交练习。</td></tr>
            <tr v-for="row in (full ? attempts : attempts.slice(0, 3))" :key="row.id">
              <td class="clip" :title="row.studentUsername">{{ row.studentUsername }}</td>
              <td class="clip" :title="row.courseName">{{ row.courseName }}</td>
              <td class="clip" :title="row.chapterTitle">{{ row.chapterTitle || '全部章节' }}</td>
              <td>{{ row.score }}</td>
              <td>{{ row.correct }}/{{ row.total }}</td>
              <td>{{ formatWhen(row.createdAt) }}</td>
              <td><button class="link" type="button" @click="attempt = row">明细</button></td>
            </tr>
          </tbody>
        </table>
      </div>
        </div>
      </component>
    <div v-if="attempts.length > 3" class="quiz-show-all"><el-button class="btn-ghost" @click="allAttempts = true">显示全部作答（{{ attempts.length }}）</el-button></div>
    </section>
    <p class="foot">题型只有单选和判断。删除题目不会改掉已经提交的成绩。非负责课程的写入会被拒绝。</p>

    <el-dialog v-model="editing" :title="form.id ? '编辑题目' : '新增题目'" width="520px" class="glass-dialog" align-center>
      <div class="field">
        <label>课程</label>
        <el-select v-model="form.courseId" :disabled="Boolean(form.id)">
          <el-option v-for="course in visibleCourses" :key="course.id" :label="course.name" :value="String(course.id)" />
        </el-select>
      </div>
      <div class="field">
        <label>章节</label>
        <p v-if="chaptersError" class="error" role="alert">{{ chaptersError }}</p>
        <el-select v-else v-model="form.chapterId" clearable placeholder="不限章节">
          <el-option v-for="chapter in chapters" :key="chapter.id" :label="chapter.title" :value="String(chapter.id)" />
        </el-select>
      </div>
      <div class="field">
        <label>题型</label>
        <el-select v-model="form.type">
          <el-option label="单选" value="single" />
          <el-option label="判断" value="boolean" />
        </el-select>
      </div>
      <div class="field"><label>题干</label><el-input v-model="form.prompt" type="textarea" :rows="3" maxlength="2000" /></div>
      <div class="field">
        <label>选项</label>
        <div v-for="(_, index) in form.options" :key="index" class="option-row">
          <el-radio v-model="form.correct" :value="index" />
          <el-input v-model="form.options[index]" maxlength="500" placeholder="选项内容" />
          <button class="text-btn" type="button" :disabled="form.options.length <= 2" @click="removeOption(index)">去掉</button>
        </div>
        <button v-if="form.type === 'single' && form.options.length < 10" class="text-btn add-option" type="button" @click="addOption">增加选项</button>
      </div>
      <p class="dialog-note">点选左侧圆点作为正确答案。判断题固定两个选项。</p>
      <div class="field"><label>解析</label><el-input v-model="form.explanation" type="textarea" :rows="2" maxlength="2000" /></div>
      <template #footer>
        <el-button class="btn-ghost" @click="editing = false">取消</el-button>
        <el-button type="primary" :disabled="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog :model-value="Boolean(deleteRow)" title="删除题目" width="480px" class="glass-dialog" align-center @close="deleteRow = null">
      <p class="dialog-note">确定删除题目「{{ deleteRow?.content?.prompt }}」？这道题会从题库移除。已经提交的练习仍按原题保留。</p>
      <template #footer>
        <el-button class="btn-ghost" @click="deleteRow = null">取消</el-button>
        <el-button type="primary" :disabled="busy" @click="confirmDelete">删除</el-button>
      </template>
    </el-dialog>

    <el-dialog :model-value="Boolean(attempt)" title="作答明细" width="560px" class="glass-dialog" align-center @close="attempt = null">
      <template v-if="attempt">
        <p class="dialog-note">{{ attempt.studentUsername }} · {{ attempt.courseName }} · {{ attempt.chapterTitle || '全部章节' }} · {{ attempt.score }} 分</p>
        <div v-for="item in attempt.items" :key="item.id" class="attempt-item">
          <p><b>{{ item.prompt }}</b></p>
          <p :class="item.isCorrect ? 'st-ok' : 'st bad'">
            学生选择 {{ optionText(item, item.selected) }}，正确答案 {{ optionText(item, item.correct) }}
          </p>
          <p v-if="item.explanation" class="dialog-note">{{ item.explanation }}</p>
        </div>
      </template>
      <template #footer>
        <el-button class="btn-ghost" @click="attempt = null">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.quiz-show-all { display: flex; justify-content: center; padding: 10px; }
.quiz-full-list { max-height: 65vh; overflow: auto; }
table.data.quiz-table {
  min-width: 0;
  table-layout: fixed;
}
.quiz-table th,
.quiz-table td {
  padding-inline: clamp(4px, 0.6vw, 9px);
}
.quiz-table .clip {
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
