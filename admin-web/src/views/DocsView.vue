<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  deleteMaterial,
  downloadMaterial,
  listCourseMaterials,
  replaceMaterial,
  reprocessMaterial,
  setMaterialPublished,
  uploadMaterial,
} from '../api/materials.js'
import PageHead from '../components/PageHead.vue'
import { useCourseLoader } from '../composables/courseLoader.js'
import { getToken } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { toast } from '../utils/toast.js'

const router = useRouter()
const { visibleCourses, selectedId, loading: coursesLoading, error: coursesError, load } = useCourseLoader(router)
const rows = ref([])
const listError = ref('')
const listing = ref(false)
const keyword = ref('')
const status = ref('全部状态')
const uploadOpen = ref(false)
const failRow = ref(null)
const uploadCourseId = ref('')
const uploadFile = ref(null)
const busy = ref(false)
const replaceTarget = ref(null)
const replaceInput = ref(null)
let listRequest

onMounted(load)

watch([visibleCourses, coursesLoading], () => {
  if (!coursesLoading.value) refresh()
}, { deep: true })

function present(material, course) {
  const name = material.filename || ''
  const extension = name.includes('.') ? name.split('.').pop().toUpperCase() : '—'
  const ready = material.parseStatus === 'READY'
  const failed = material.parseStatus === 'FAILED'
  return {
    ...material,
    courseId: course.id,
    courseName: course.name,
    name,
    type: extension,
    parse: ready ? '成功' : failed ? '失败' : '解析中',
    parseKind: ready ? 'ok' : failed ? 'bad' : '',
    locate: ready ? `${material.chunkCount} 个片段` : '—',
    publish: material.published ? '已发布' : ready ? '未发布' : '不可发布',
    publishKind: material.published ? 'ok' : '',
  }
}

function matchesStatus(row) {
  if (status.value === '全部状态') return true
  if (status.value === '已发布') return row.publish === '已发布'
  if (status.value === '解析成功') return row.parse === '成功'
  if (status.value === '解析失败') return row.parse === '失败'
  return row.parse === '解析中'
}

const filtered = computed(() => rows.value.filter((row) => row.name.includes(keyword.value.trim()) && matchesStatus(row)))

async function refresh() {
  const token = getToken()
  const courses = visibleCourses.value
  if (!token || coursesLoading.value) return
  listRequest?.abort()
  const request = new AbortController()
  listRequest = request
  if (courses.length === 0) {
    rows.value = []
    listError.value = ''
    listing.value = false
    return
  }
  listing.value = true
  listError.value = ''
  try {
    const groups = await Promise.all(courses.map(async (course) => {
      try {
        const result = await listCourseMaterials(token, course.id, request.signal)
        const data = Array.isArray(result.data) ? result.data : []
        return data.map((material) => present(material, course))
      } catch (error) {
        if (error.code === 401) throw error
        return []
      }
    }))
    if (listRequest !== request || token !== getToken()) return
    rows.value = groups.flat()
  } catch (error) {
    if (listRequest !== request || token !== getToken()) return
    if (await redirectIfUnauthorized(error, router, token)) return
    rows.value = []
    listError.value = error.message
  } finally {
    if (listRequest === request) {
      listRequest = undefined
      listing.value = false
    }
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
    if (error.code === 409) await refresh()
  } finally {
    busy.value = false
  }
}

function openUpload() {
  uploadCourseId.value = selectedId.value !== 'all' ? selectedId.value : (visibleCourses.value[0] ? String(visibleCourses.value[0].id) : '')
  uploadFile.value = null
  uploadOpen.value = true
}

function onUploadFile(event) {
  uploadFile.value = event.target.files?.[0] || null
}

function submitUpload() {
  if (!uploadCourseId.value) {
    toast('请先选择课程')
    return
  }
  if (!uploadFile.value) {
    toast('请先选择文件')
    return
  }
  const courseId = uploadCourseId.value
  const file = uploadFile.value
  uploadOpen.value = false
  run((token) => uploadMaterial(token, courseId, file))
}

function chooseReplace(row) {
  replaceTarget.value = row
  replaceInput.value?.click()
}

function onReplaceFile(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  const row = replaceTarget.value
  replaceTarget.value = null
  if (!file || !row) return
  run((token) => replaceMaterial(token, row.courseId, row, file))
}
</script>

<template>
  <div class="desk-page">
  <PageHead title="资料管理" en="Materials" description="上传后立即解析。只有解析成功的资料可以发布，失败时显示原因。">
    <el-input v-model="keyword" class="tool-search" placeholder="按名称查找" clearable />
    <el-select v-model="status" class="tool-status">
      <el-option label="全部状态" value="全部状态" />
      <el-option label="解析中" value="解析中" />
      <el-option label="解析成功" value="解析成功" />
      <el-option label="解析失败" value="解析失败" />
      <el-option label="已发布" value="已发布" />
    </el-select>
    <el-button type="primary" @click="openUpload">上传资料</el-button>
  </PageHead>
  <p v-if="coursesLoading || listing" class="foot">正在读取资料…</p>
  <p v-else-if="coursesError || listError" class="error" role="alert">{{ coursesError || listError }}</p>
  <div class="sheet">
  <table class="data">
    <thead>
      <tr><th>资料名称</th><th>课程</th><th>类型</th><th>解析</th><th>定位信息</th><th>发布</th><th>操作</th></tr>
    </thead>
    <tbody>
      <tr v-if="!listing && filtered.length === 0"><td colspan="7">没有符合条件的资料。</td></tr>
      <tr v-for="row in filtered" :key="row.id">
        <td>{{ row.name }}</td>
        <td>{{ row.courseName }}</td>
        <td>{{ row.type }}</td>
        <td :class="row.parseKind === 'ok' ? 'st-ok' : row.parseKind === 'bad' ? 'st bad' : 'st'">{{ row.parse }}</td>
        <td>{{ row.locate }}</td>
        <td :class="row.publishKind === 'ok' ? 'st-ok' : 'st'">{{ row.publish }}</td>
        <td>
          <template v-if="row.parse === '成功' && row.published">
            <button class="link" type="button" :disabled="busy" @click="downloadMaterial(getToken(), row.courseId, row).catch((error) => toast(error.message))">下载</button>
            <button class="link" type="button" :disabled="busy" @click="run((token) => setMaterialPublished(token, row.courseId, row, false))">下架</button>
          </template>
          <template v-else-if="row.parse === '成功'">
            <button class="link" type="button" :disabled="busy" @click="run((token) => setMaterialPublished(token, row.courseId, row, true))">发布</button>
            <button class="link" type="button" :disabled="busy" @click="chooseReplace(row)">替换</button>
            <button class="link" type="button" :disabled="busy" @click="run((token) => deleteMaterial(token, row.courseId, row))">删除</button>
          </template>
          <template v-else>
            <button class="link" type="button" @click="failRow = row">原因</button>
            <button class="link" type="button" :disabled="busy" @click="run((token) => reprocessMaterial(token, row.courseId, row))">重试</button>
            <button class="link" type="button" :disabled="busy" @click="chooseReplace(row)">替换</button>
          </template>
        </td>
      </tr>
    </tbody>
  </table>
  </div>
  <p class="foot">列表、上传、重试、发布和下架都走当前课程的资料接口。解析失败不能发布；版本冲突时会提示重新确认。</p>
  <input ref="replaceInput" class="file-input" type="file" accept=".pdf,.docx,.txt,.ppt,.pptx,.xls,.xlsx" @change="onReplaceFile" />

  <el-dialog v-model="uploadOpen" title="上传资料" width="480px" class="glass-dialog" align-center>
    <p class="dialog-note">支持文本型 PDF、DOCX、TXT，以及 PPT、PPTX、XLS、XLSX。单文件不超过 10 MB，上传后立即解析。</p>
    <div class="field">
      <label>课程</label>
      <el-select v-model="uploadCourseId">
        <el-option v-for="course in visibleCourses" :key="course.id" :label="course.name" :value="String(course.id)" />
      </el-select>
    </div>
    <div class="field">
      <label>文件</label>
      <input class="file-picker" type="file" accept=".pdf,.docx,.txt,.ppt,.pptx,.xls,.xlsx" @change="onUploadFile" />
    </div>
    <template #footer>
      <el-button class="btn-ghost" @click="uploadOpen = false">取消</el-button>
      <el-button type="primary" :disabled="busy" @click="submitUpload">开始解析</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="Boolean(failRow)" title="解析失败" width="480px" class="glass-dialog" align-center @close="failRow = null">
    <p class="dialog-note">{{ failRow?.name }}</p>
    <p class="dialog-note">{{ failRow?.errorMessage || '没有返回失败原因。' }}</p>
    <p class="dialog-note">失败资料不能发布。可以重试，或替换为可提取文本的文件。</p>
    <template #footer>
      <el-button class="btn-ghost" @click="failRow = null">关闭</el-button>
    </template>
  </el-dialog>
  </div>
</template>
