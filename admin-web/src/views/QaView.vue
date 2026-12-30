<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { getQaRecord, listQaRecords } from '../api/qa.js'
import PageHead from '../components/PageHead.vue'
import { useCourseLoader } from '../composables/courseLoader.js'
import { answerReasonLabel, answerStatusText, feedbackLabel, formatWhen, sourceLabel } from '../learning.js'
import { getToken } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { toast } from '../utils/toast.js'

const router = useRouter()
const { visibleCourses, loading: coursesLoading, error: coursesError, load } = useCourseLoader(router)
const rows = ref([])
const listError = ref('')
const listing = ref(false)
const filter = ref('all')
const page = ref(1)
const pageSize = 20
const total = ref(0)
const pageCount = ref(1)
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref(null)
const filters = [
  { label: '全部', value: 'all' },
  { label: '已生成', value: 'status:generated' },
  { label: '未找到依据', value: 'status:no_evidence' },
  { label: '仅返回原文', value: 'status:retrieval_only' },
  { label: '来源已变更', value: 'status:sources_changed' },
  { label: '有帮助', value: 'feedback:helpful' },
  { label: '没有帮助', value: 'feedback:unhelpful' },
  { label: '未反馈', value: 'feedback:unrated' },
]
let listRequest
let detailRequest
const maxConcurrentCourses = 2

watch([visibleCourses, coursesLoading], () => {
  closeDetail()
  listRequest?.abort()
  page.value = 1
  if (!coursesLoading.value) refresh()
}, { deep: true, immediate: true })

onMounted(load)
onBeforeUnmount(() => {
  listRequest?.abort()
  closeDetail()
})

function query() {
  const [kind, value] = filter.value.split(':')
  if (kind === 'status') return { status: value }
  if (kind === 'feedback') return { feedback: value }
  return {}
}

function changeFilter() {
  page.value = 1
  refresh()
}

function changePage(next) {
  page.value = next
  refresh()
}

function statusClass(status) {
  if (status === 'generated') return 'st-ok'
  if (status === 'no_evidence' || status === 'sources_changed') return 'st bad'
  return 'st'
}

function feedbackClass(value) {
  if (value === 'helpful') return 'st-ok'
  if (value === 'unhelpful') return 'st bad'
  return 'st'
}

function studentLabel(row) {
  const number = String(row.studentNo ?? '').trim()
  const name = String(row.studentName ?? '').trim()
  if (!number || !name || number === name) return '学生信息缺失'
  return [number, name].join(' ')
}

async function refresh() {
  const token = getToken()
  const courses = visibleCourses.value
  if (!token || coursesLoading.value) return
  listRequest?.abort()
  rows.value = []
  if (courses.length === 0) {
    listRequest = undefined
    total.value = 0
    pageCount.value = 1
    listError.value = ''
    listing.value = false
    return
  }
  const request = new AbortController()
  listRequest = request
  listing.value = true
  listError.value = ''
  try {
    const failures = []
    const params = { page: page.value, pageSize, ...query() }
    const groups = []
    async function loadCourse(course) {
      try {
        const result = await listQaRecords(token, course.id, params, request.signal)
        const data = result.data || {}
        return {
          total: Number(data.total) || 0,
          items: (Array.isArray(data.items) ? data.items : []).map((item) => ({
            ...item,
            courseId: course.id,
            courseName: course.name,
          })),
        }
      } catch (error) {
        if (error.code === 401 || error.name === 'AbortError') throw error
        failures.push(error.message || '问答记录加载失败')
        return null
      }
    }
    for (let i = 0; i < courses.length; i += maxConcurrentCourses) {
      if (request.signal.aborted || token !== getToken()) return
      const batch = courses.slice(i, i + maxConcurrentCourses)
      groups.push(...await Promise.all(batch.map(loadCourse)))
    }
    if (request.signal.aborted || token !== getToken()) return
    const loaded = groups.filter(Boolean)
    rows.value = loaded.flatMap((group) => group.items)
    total.value = loaded.reduce((sum, group) => sum + group.total, 0)
    pageCount.value = Math.max(1, ...loaded.map((group) => Math.ceil(group.total / pageSize)), 1)
    listError.value = failures[0] || ''
  } catch (error) {
    if (request.signal.aborted || token !== getToken()) return
    request.abort()
    if (error.name === 'AbortError') return
    if (await redirectIfUnauthorized(error, router, token)) return
    rows.value = []
    total.value = 0
    listError.value = error.message || '问答记录加载失败'
  } finally {
    if (listRequest === request) {
      listRequest = undefined
      listing.value = false
    }
  }
}

async function openDetail(row) {
  detailRequest?.abort()
  const request = new AbortController()
  detailRequest = request
  detailOpen.value = true
  detailLoading.value = true
  detailError.value = ''
  detail.value = { ...row, result: null }
  const token = getToken()
  try {
    const result = await getQaRecord(token, row.courseId, row.questionId, request.signal)
    if (request.signal.aborted || token !== getToken()) return
    const { studentNo, studentName } = result.data
    for (const item of rows.value) {
      if (item === row || (studentNo && item.studentNo === studentNo)) {
        item.studentNo = studentNo
        item.studentName = studentName
      }
    }
    detail.value = { ...row, ...result.data, studentNo, studentName }
  } catch (error) {
    if (request.signal.aborted || token !== getToken()) return
    if (await redirectIfUnauthorized(error, router, token)) return
    detailError.value = error.message || '详情读取失败'
    toast(detailError.value)
  } finally {
    if (detailRequest === request) {
      detailLoading.value = false
      detailRequest = undefined
    }
  }
}

function closeDetail() {
  detailRequest?.abort()
  detailRequest = undefined
  detailLoading.value = false
  detailOpen.value = false
  detail.value = null
  detailError.value = ''
}
</script>

<template>
  <div class="desk-page">
    <PageHead title="问答与反馈" en="Feedback" description="查看负责课程里的学生提问、当前来源和反馈。详情每次重新读取。">
      <el-select v-model="filter" class="tool-qa" @change="changeFilter">
        <el-option v-for="item in filters" :key="item.value" :label="item.label" :value="item.value" />
      </el-select>
    </PageHead>
    <p v-if="coursesLoading || listing" class="foot">正在读取问答…</p>
    <div v-else-if="coursesError || listError" class="foot">
      <p class="error" role="alert">{{ coursesError || listError }}</p>
      <el-button class="btn-ghost" @click="coursesError ? load({ force: true }) : refresh()">重新加载</el-button>
    </div>
    <div class="sheet">
      <table class="data qa-records">
        <colgroup>
          <col>
          <col style="width: 12%">
          <col style="width: 18%">
          <col style="width: 15%">
          <col style="width: 11%">
          <col style="width: 12%">
          <col style="width: 92px">
        </colgroup>
        <thead>
          <tr><th>问题</th><th>课程</th><th>学生</th><th>回答状态</th><th>反馈</th><th>时间</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-if="!coursesLoading && !coursesError && !listing && !listError && rows.length === 0"><td colspan="7">没有符合条件的记录。</td></tr>
          <tr v-for="row in rows" :key="`${row.courseId}-${row.questionId}`">
            <td class="qa-question" :title="row.question">{{ row.question }}</td>
            <td>{{ row.courseName }}</td>
            <td>{{ studentLabel(row) }}</td>
            <td :class="statusClass(row.originalStatus)">{{ answerStatusText[row.originalStatus] || row.originalStatus }}</td>
            <td :class="feedbackClass(row.feedback)">{{ feedbackLabel(row.feedback) }}</td>
            <td>{{ formatWhen(row.createdAt) }}</td>
            <td><button class="link" type="button" @click="openDetail(row)">详情</button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="pageCount > 1" class="pager">
      <button class="text-btn" type="button" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
      <span>第 {{ page }} / {{ pageCount }} 页，共 {{ total }} 条</span>
      <button class="text-btn" type="button" :disabled="page >= pageCount" @click="changePage(page + 1)">下一页</button>
    </div>
    <p class="foot">来源下架或替换后，详情只保留问题和“来源已变更”，旧回答与引用会被清空。非负责课程会返回找不到记录。</p>

    <el-dialog :model-value="detailOpen" title="问答详情" width="560px" class="glass-dialog" align-center @close="closeDetail">
      <template v-if="detail">
        <p class="dialog-note"><b>问题：</b>{{ detail.question }}</p>
        <p class="dialog-note">{{ detail.courseName }} · {{ studentLabel(detail) }} · {{ formatWhen(detail.createdAt) }}</p>
        <p class="dialog-note">完成时：{{ answerStatusText[detail.originalStatus] || detail.originalStatus }} · 反馈：{{ feedbackLabel(detail.feedback) }}</p>
        <p v-if="detailLoading" class="dialog-note">正在读取当前来源…</p>
        <p v-else-if="detailError" class="error" role="alert">{{ detailError }}</p>
        <template v-else-if="detail.result">
          <p class="dialog-note">当前状态：{{ answerStatusText[detail.result.status] || detail.result.status }}</p>
          <p v-if="detail.result.status === 'sources_changed'" class="dialog-note">资料已变更，旧回答、引用和相关原文已清空。</p>
          <p class="dialog-note">回答：{{ detail.result.answer || '—' }}</p>
          <p v-if="detail.result.reason" class="dialog-note">原因：{{ answerReasonLabel(detail.result.reason) }}</p>
          <div v-if="detail.result.citations?.length">
            <p class="dialog-note"><b>引用</b></p>
            <p v-for="source in detail.result.citations" :key="source.chunkId" class="dialog-note">{{ sourceLabel(source) }}</p>
          </div>
          <div v-else-if="detail.result.evidence?.length">
            <p class="dialog-note"><b>相关原文</b></p>
            <p v-for="hit in detail.result.evidence" :key="hit.source?.chunkId" class="dialog-note">{{ sourceLabel(hit.source) }}</p>
          </div>
          <p v-else class="dialog-note">没有可核对的引用。</p>
        </template>
      </template>
      <template #footer>
        <el-button class="btn-ghost" @click="closeDetail">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
table.data.qa-records {
  min-width: 0;
  table-layout: fixed;
}

.qa-records th,
.qa-records td {
  padding-inline: clamp(5px, 0.65vw, 12px);
  white-space: normal;
  overflow-wrap: anywhere;
  line-height: 1.5;
}

.qa-records td.qa-question {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.qa-records td:last-child .link {
  white-space: nowrap;
}
</style>
