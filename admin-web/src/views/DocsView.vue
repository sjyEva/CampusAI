<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { listChapters } from '../api/courses.js'
import {
  assignMaterialChapter,
  deleteMaterial,
  downloadMaterial,
  fetchMaterialFile,
  fetchOfficePreview,
  fetchPreviewText,
  readPdf,
  listCourseMaterials,
  materialPreviewKind,
  replaceMaterial,
  reprocessMaterial,
  setMaterialPublished,
  uploadMaterial,
} from '../api/materials.js'
import PageHead from '../components/PageHead.vue'
import { useCourseLoader } from '../composables/courseLoader.js'
import { getToken, profile } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { toast } from '../utils/toast.js'
import { selectedMaterialFiles } from '../utils/materialFilePicker.js'

const PdfReader = defineAsyncComponent(() => import('../components/PdfReader.vue'))
const router = useRouter()
const { visibleCourses, selectedId, loading: coursesLoading, error: coursesError, load } = useCourseLoader(router)
const rows = ref([])
const listError = ref('')
const listing = ref(false)
const keyword = ref('')
const status = ref('全部状态')
const chapter = ref('全部章节')
const uploadOpen = ref(false)
const failRow = ref(null)
const deleteRow = ref(null)
const uploadCourseId = ref('')
const uploadChapterId = ref('')
const uploadChapters = ref([])
const uploadChaptersError = ref('')
const uploadFile = ref(null)
const busy = ref(false)
const replaceTarget = ref(null)
const replaceInput = ref(null)
const chapterRow = ref(null)
const chapterChoices = ref([])
const chapterChoice = ref('')
const preview = ref(null)
let previewUrl = ''
let previewRequest = null
let listRequest
onBeforeUnmount(() => {
  listRequest?.abort()
  listRequest = undefined
})

onMounted(load)

watch([visibleCourses, coursesLoading], () => {
  rows.value = []
  chapter.value = '全部章节'
  if (coursesLoading.value) listRequest?.abort()
  else refresh()
}, { deep: true, immediate: true })

watch([uploadOpen, () => uploadCourseId.value], ([open], _, onCleanup) => {
  if (!open) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loadUploadChapters(controller.signal)
})

function present(material, course, titles) {
  const name = material.filename || ''
  const extension = name.includes('.') ? name.split('.').pop().toUpperCase() : '—'
  const ready = material.parseStatus === 'READY'
  const failed = material.parseStatus === 'FAILED'
  const publish = ready ? (material.published ? '已发布' : '未发布') : (failed ? '解析失败' : '解析中')
  const chapterTitle = material.chapterId == null
    ? '未分章'
    : titles[material.chapterId] || `章节 ${material.chapterId}`
  return {
    ...material,
    courseId: course.id,
    courseName: course.name,
    name,
    type: extension,
    chapterTitle,
    parse: ready ? '成功' : failed ? '失败' : '解析中',
    publish,
    statusDetail: failed
      ? ['解析失败，无法发布', material.errorMessage].filter(Boolean).join('。')
      : ready ? `解析成功，${publish}` : '资料解析中，完成后可发布',
  }
}

function matchesStatus(row) {
  if (status.value === '全部状态') return true
  if (status.value === '已发布' || status.value === '未发布') return row.publish === status.value
  if (status.value === '解析成功') return row.parse === '成功'
  if (status.value === '解析失败') return row.parse === '失败'
  return row.parse === '解析中'
}

const chapterOptions = computed(() => ['全部章节', ...new Set(rows.value.map((row) => row.chapterTitle))])

const filtered = computed(() => rows.value.filter((row) => {
  const nameOk = row.name.includes(keyword.value.trim())
  const chapterOk = chapter.value === '全部章节' || row.chapterTitle === chapter.value
  return nameOk && chapterOk && matchesStatus(row)
}))

const selected = ref([])
watch(filtered, () => { selected.value = [] })
async function batchPublish(publish) {
  if (busy.value) return
  const targets = filtered.value.filter(row => selected.value.includes(row.id) && row.parse === '成功' && row.published !== publish)
  if (!targets.length) return toast('没有符合此操作条件的资料')
  if (!window.confirm(`确认${publish ? '发布' : '下架'}这 ${targets.length} 份资料？`)) return
  await run(async token => {
    const failed = []
    let done = 0
    for (const row of targets) {
      try {
        await setMaterialPublished(token, row.courseId, row, publish)
        done++
      } catch (error) {
        if (error.code === 401) throw error
        failed.push(row.name + '：' + error.message)
      }
    }
    toast(`已完成 ${done} 份` + (failed.length ? '；失败：' + failed.join('、') : ''))
  })
}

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
    const failures = []
    const groups = await Promise.all(courses.map(async (course) => {
      try {
        const [materials, chapters] = await Promise.all([
          listCourseMaterials(token, course.id, request.signal),
          listChapters(token, course.id, request.signal),
        ])
        const titles = {}
        for (const chapter of chapters.data || []) titles[chapter.id] = chapter.title
        const data = Array.isArray(materials.data) ? materials.data : []
        return data.map((material) => present(material, course, titles))
      } catch (error) {
        if (error.code === 401 || error.name === 'AbortError') throw error
        failures.push(error.message || '资料列表加载失败')
        return null
      }
    }))
    if (listRequest !== request || token !== getToken()) return
    const loaded = groups.filter((group) => group).flat()
    rows.value = loaded
    listError.value = failures.length === 0 ? '' : failures[0]
  } catch (error) {
    if (listRequest !== request || token !== getToken()) return
    if (error.name === 'AbortError') return
    if (await redirectIfUnauthorized(error, router, token)) return
    rows.value = []
    listError.value = error.message || '资料列表加载失败'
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
  uploadChapterId.value = ''
  uploadChapters.value = []
  uploadChaptersError.value = ''
  uploadFile.value = null
  uploadOpen.value = true
}

async function loadUploadChapters(signal) {
  const courseId = uploadCourseId.value
  uploadChapterId.value = ''
  uploadChapters.value = []
  uploadChaptersError.value = ''
  if (!courseId) return
  try {
    const result = await listChapters(getToken(), courseId, signal)
    if (signal.aborted || uploadCourseId.value !== courseId) return
    uploadChapters.value = Array.isArray(result.data) ? result.data : []
    if (uploadChapters.value.length === 1) uploadChapterId.value = String(uploadChapters.value[0].id)
  } catch (error) {
    if (signal.aborted || uploadCourseId.value !== courseId) return
    uploadChaptersError.value = error.message || '章节读取失败'
  }
}

function onUploadFile(event) {
  uploadFile.value = selectedMaterialFiles(event.target)[0] || null
}

function submitUpload() {
  if (!uploadCourseId.value) {
    toast('请先选择课程')
    return
  }
  if (!uploadChapterId.value) {
    toast(uploadChapters.value.length ? '请先选择章节' : '这门课还没有章节，请先在课程页添加')
    return
  }
  if (!uploadFile.value) {
    toast('请先选择文件')
    return
  }
  const courseId = uploadCourseId.value
  const chapterId = Number(uploadChapterId.value)
  const file = uploadFile.value
  uploadOpen.value = false
  run(async (token) => {
    const result = await uploadMaterial(token, courseId, file, chapterId)
    toast(`已上传，资料 ID ${result.data?.id || ''}`)
  })
}

function chooseReplace(row) {
  replaceTarget.value = row
  replaceInput.value?.click()
}

function onReplaceFile(event) {
  const [file] = selectedMaterialFiles(event.target)
  event.target.value = ''
  const row = replaceTarget.value
  replaceTarget.value = null
  if (!file || !row) return
  run((token) => replaceMaterial(token, row.courseId, row, file))
}

async function confirmDelete() {
  const row = deleteRow.value
  if (!row) return
  await run((token) => deleteMaterial(token, row.courseId, row))
  if (deleteRow.value === row) deleteRow.value = null
}

async function openChapter(row) {
  chapterRow.value = row
  chapterChoice.value = row.chapterId == null ? '' : String(row.chapterId)
  chapterChoices.value = []
  try {
    const result = await listChapters(getToken(), row.courseId)
    if (chapterRow.value?.id !== row.id) return
    chapterChoices.value = Array.isArray(result.data) ? result.data : []
  } catch (error) {
    toast(error.message || '章节读取失败')
  }
}

function saveChapter() {
  const row = chapterRow.value
  if (!row || !chapterChoice.value) {
    toast('请选择本章资料所属章节')
    return
  }
  const chapterId = Number(chapterChoice.value)
  chapterRow.value = null
  run((token) => assignMaterialChapter(token, row.courseId, row, chapterId))
}

async function copyId(row) {
  try {
    await navigator.clipboard.writeText(row.id)
    toast('已复制资料 ID，可到学生端核对同一条资料')
  } catch {
    toast(row.id)
  }
}

function download(row) {
  run((token) => downloadMaterial(token, row.courseId, row))
}

function releasePreviewUrl() {
  if (previewUrl) URL.revokeObjectURL(previewUrl)
  previewUrl = ''
}

function stopPreviewRequest() {
  previewRequest?.abort()
  previewRequest = null
}

function closePreview() {
  stopPreviewRequest()
  releasePreviewUrl()
  preview.value = null
}

onBeforeUnmount(closePreview)
watch(profile, closePreview, { flush: 'sync' })

async function openPreview(row) {
  stopPreviewRequest()
  const controller = new AbortController()
  previewRequest = controller
  releasePreviewUrl()
  const kind = materialPreviewKind(row.name)
  const loads = kind.kind === 'text' || kind.kind === 'pdf' || kind.kind === 'image' || kind.kind === 'office-pdf'
  preview.value = { ...kind, name: row.name, row, loading: loads }
  if (!loads) return
  const token = getToken()
  const { signal } = controller
  const active = () => !signal.aborted && token === getToken()
  async function loadMoreText() {
    const view = preview.value
    if (!active() || view.reading || view.nextOffset == null) return
    view.reading = true
    view.textError = ''
    try {
      const { data } = await fetchPreviewText(token, row, view.nextOffset, signal)
      if (!active()) return
      view.sources.push(...data.sources)
      view.nextOffset = data.nextOffset
    } catch (error) {
      if (!active()) return
      if ([401, 403, 404, 409].includes(error.code)) return failed(error)
      view.textError = error.message || '课件正文读取失败'
    } finally {
      view.reading = false
    }
  }
  async function failed(error) {
    if (!active()) return
    if (kind.kind === 'office-pdf' && [408, 422, 503, 504].includes(error.code)) {
      const hasText = row.published && row.parseStatus === 'READY'
      preview.value = {
        kind: 'office-fallback', row, name: row.name, note: error.message, downloadable: true,
        sources: [], hasText, nextOffset: hasText ? 0 : null, loadMoreText,
      }
      if (hasText) await loadMoreText()
      return
    }
    stopPreviewRequest()
    releasePreviewUrl()
    if (error.code === 401) {
      preview.value = null
      await redirectIfUnauthorized(error, router, token)
      return
    }
    const note = error.message || '无法打开这份资料'
    if ([403, 404, 409].includes(error.code)) {
      preview.value = null
      toast(note)
      if (error.code === 409) refresh()
      return
    }
    preview.value = { name: row.name, row, kind: 'error', note, downloadable: true }
  }

  try {
    if (kind.kind === 'pdf') {
      const eventId = crypto.randomUUID()
      const cover = await readPdf(token, row, signal, eventId)
      if (!active()) return
      function openReader() {
        if (!active()) return
        releasePreviewUrl()
        const loadRange = (begin, end, total) => {
          signal.throwIfAborted()
          return readPdf(token, row, signal, !cover && begin === 0 ? eventId : null, { begin, end, total })
        }
        preview.value = { kind: 'reader', row, name: row.name, loadRange, failed, eventId, downloadable: true }
      }
      if (!cover) return openReader()
      previewUrl = URL.createObjectURL(cover)
      preview.value = { kind: 'cover', row, name: row.name, url: previewUrl, openReader, downloadable: true }
      return
    }
    const blob = kind.kind === 'office-pdf'
      ? await fetchOfficePreview(getToken(), row.courseId, row, controller.signal)
      : await fetchMaterialFile(getToken(), row.courseId, row, controller.signal)
    if (!active()) return
    if (kind.kind === 'office-pdf') {
      preview.value = { kind: 'slides', continuous: !kind.slides, row, name: row.name, file: blob, failed, downloadable: true }
      return
    }
    if (kind.kind === 'text') {
      const text = await blob.text()
      if (!active()) return
      const shown = text.length > 100000 ? `${text.slice(0, 100000)}\n\n……后面的内容请下载完整文件查看。` : text
      preview.value = { ...preview.value, loading: false, text: shown || '文件是空的。' }
      return
    }
    previewUrl = URL.createObjectURL(kind.type ? new Blob([blob], { type: kind.type }) : blob)
    preview.value = { ...preview.value, loading: false, url: previewUrl }
  } catch (error) {
    await failed(error)
  }
}
</script>

<template>
  <div class="desk-page">
  <PageHead title="资料管理" en="Materials" description="上传时绑定章节。只有解析成功的资料可以发布，失败时显示原因。">
    <el-input v-model="keyword" class="tool-search" placeholder="按名称查找" clearable />
    <el-select v-model="chapter" class="tool-chapter">
      <el-option v-for="item in chapterOptions" :key="item" :label="item" :value="item" />
    </el-select>
    <el-select v-model="status" class="tool-status">
      <el-option label="全部状态" value="全部状态" />
      <el-option label="解析中" value="解析中" />
      <el-option label="解析成功" value="解析成功" />
      <el-option label="解析失败" value="解析失败" />
      <el-option label="已发布" value="已发布" />
      <el-option label="未发布" value="未发布" />
    </el-select>
    <el-button type="primary" @click="openUpload">上传资料</el-button>
  </PageHead>
  <p v-if="coursesLoading || listing" class="foot">正在读取资料…</p>
  <div v-else-if="coursesError || listError" class="foot">
    <p class="error" role="alert">{{ coursesError || listError }}</p>
    <el-button class="btn-ghost" @click="coursesError ? load({ force: true }) : refresh()">重新加载</el-button>
  </div>
  <div class="sheet">
  <div v-if="selected.length" class="batch-toolbar"><span>已选 {{ selected.length }} 份</span>
    <el-button size="small" type="primary" :disabled="busy" @click="batchPublish(true)">批量发布</el-button>
    <el-button size="small" class="btn-ghost" :disabled="busy" @click="batchPublish(false)">批量下架</el-button>
  </div>
  <table class="data materials">
    <thead>
      <tr><th style="width:36px"><input type="checkbox" aria-label="全选当前结果" :disabled="busy || !filtered.length" :checked="filtered.length > 0 && selected.length === filtered.length" @change="selected = $event.target.checked ? filtered.map(row => row.id) : []"></th><th class="col-name">资料名称</th><th class="col-course">课程</th><th class="col-chapter">章节</th><th class="col-type">类型</th><th class="col-publish">资料状态</th><th class="col-actions">操作</th></tr>
    </thead>
    <tbody>
      <tr v-if="!coursesLoading && !listing && !coursesError && !listError && filtered.length === 0"><td colspan="7">没有符合条件的资料。</td></tr>
      <tr v-for="row in filtered" :key="row.id">
        <td><input type="checkbox" v-model="selected" :value="row.id" :disabled="busy" :aria-label="row.name"></td><td class="col-name">
          <div class="material-name" :title="row.name">{{ row.name }}</div>
          <button class="id-copy" type="button" @click="copyId(row)">复制资料 ID</button>
        </td>
        <td class="col-course" :title="row.courseName">{{ row.courseName }}</td>
        <td class="col-chapter" :title="row.chapterTitle"><div class="material-name">{{ row.chapterTitle }}</div></td>
        <td class="col-type" :title="row.type">{{ row.type }}</td>
        <td class="col-publish" :title="row.statusDetail" :class="row.parse === '失败' ? 'st bad' : row.published ? 'st-ok' : 'st'">{{ row.publish }}</td>
        <td class="col-actions">
          <button class="link" type="button" :disabled="busy" @click="openPreview(row)">预览</button>
          <button class="link" type="button" :disabled="busy" @click="openChapter(row)">章节</button>
          <template v-if="row.parse === '成功' && row.published">
            <button class="link" type="button" :disabled="busy" @click="download(row)">下载</button>
            <button class="link" type="button" :disabled="busy" @click="run((token) => setMaterialPublished(token, row.courseId, row, false))">下架</button>
          </template>
          <template v-else-if="row.parse === '成功'">
            <button class="link" type="button" :disabled="busy" @click="run((token) => setMaterialPublished(token, row.courseId, row, true))">发布</button>
            <button class="link" type="button" :disabled="busy" @click="chooseReplace(row)">替换</button>
            <button class="link" type="button" :disabled="busy" @click="deleteRow = row">删除</button>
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
  <p class="foot">上传会带上所选章节。文本、图片、PDF，以及 DOCX、PPT 和 PPTX 可以在页面里预览。下载若发现版本已变，只提示错误，不会保存损坏文件。删除前会再确认一次。</p>
  <input ref="replaceInput" class="file-input" type="file" accept=".pdf,.docx,.txt,.ppt,.pptx,.xls,.xlsx" @change="onReplaceFile" />

  <el-dialog v-model="uploadOpen" title="上传资料" width="480px" class="glass-dialog" align-center>
    <p class="dialog-note">支持文本型 PDF、DOCX、TXT，以及 PPT、PPTX、XLS、XLSX。单文件不超过 10 MB，必须指定本章资料所属章节。</p>
    <div class="field">
      <label>课程</label>
      <el-select v-model="uploadCourseId">
        <el-option v-for="course in visibleCourses" :key="course.id" :label="course.name" :value="String(course.id)" />
      </el-select>
    </div>
    <div class="field">
      <label>章节</label>
      <p v-if="uploadChaptersError" class="error" role="alert">{{ uploadChaptersError }}</p>
      <el-select v-else v-model="uploadChapterId" placeholder="选择章节">
        <el-option v-for="chapter in uploadChapters" :key="chapter.id" :label="chapter.title" :value="String(chapter.id)" />
      </el-select>
    </div>
    <div class="field">
      <label>文件</label>
      <input class="file-picker" type="file" accept=".pdf,.docx,.txt,.ppt,.pptx,.xls,.xlsx" @change="onUploadFile" />
    </div>
    <template #footer>
      <el-button class="btn-ghost" @click="uploadOpen = false">取消</el-button>
      <el-button type="primary" :disabled="busy || !uploadFile" @click="submitUpload">开始解析</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="Boolean(chapterRow)" title="调整章节" width="480px" class="glass-dialog" align-center @close="chapterRow = null">
    <p class="dialog-note">{{ chapterRow?.name }} 仍使用原来的资料 ID。只改所属章节，不改变文件和版本。</p>
    <div class="field">
      <label>章节</label>
      <el-select v-model="chapterChoice" placeholder="选择章节">
        <el-option v-for="chapter in chapterChoices" :key="chapter.id" :label="chapter.title" :value="String(chapter.id)" />
      </el-select>
    </div>
    <template #footer>
      <el-button class="btn-ghost" @click="chapterRow = null">取消</el-button>
      <el-button type="primary" :disabled="busy" @click="saveChapter">保存</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="Boolean(deleteRow)" title="删除资料" width="480px" class="glass-dialog" align-center @close="deleteRow = null">
    <p v-if="deleteRow" class="dialog-note">确定删除课程「{{ deleteRow.courseName }}」中的资料「{{ deleteRow.name }}」？文件、解析结果和这个资料 ID 都会去掉，只能重新上传。</p>
    <template #footer>
      <el-button class="btn-ghost" @click="deleteRow = null">取消</el-button>
      <el-button type="primary" :disabled="busy" @click="confirmDelete">删除</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="Boolean(preview)" :title="`预览 · ${preview?.name || '资料'}`" width="860px" class="glass-dialog" align-center @close="closePreview">
    <p v-if="preview?.loading" class="dialog-note">{{ preview.kind === 'office-pdf' ? '正在把 Word 或 PPT 转成 PDF…' : '正在读取文件…' }}</p>
    <pre v-else-if="preview?.kind === 'text'" class="preview-text">{{ preview.text }}</pre>
    <template v-else-if="preview?.kind === 'cover'">
      <p class="dialog-note">第 1 页 <el-button @click="preview.openReader()">阅读全文</el-button></p>
      <img class="preview-image" :src="preview.url" :alt="preview.name + ' 第 1 页'" />
    </template>
    <PdfReader v-else-if="preview?.kind === 'reader'" :key="preview.eventId" :load-range="preview.loadRange" @failure="preview.failed" />
    <PdfReader v-else-if="preview?.kind === 'slides'" :key="preview.row.id" :file="preview.file" :continuous="preview.continuous" @failure="preview.failed" />
    <template v-else-if="preview?.kind === 'office-fallback'">
      <p class="dialog-note">{{ preview.note }}</p>
      <template v-if="preview.hasText">
        <template v-if="preview.sources.length">
          <p class="dialog-note">已解析的正文</p>
          <div class="preview-text">
            <p v-for="source in preview.sources" :key="source.chunkId"><strong v-if="source.slideNumber">第 {{ source.slideNumber }} 张　</strong>{{ source.text }}</p>
          </div>
        </template>
        <p v-if="preview.reading" class="dialog-note" role="status">正在读取正文…</p>
        <p v-else-if="preview.textError" class="dialog-note" role="alert">{{ preview.textError }}</p>
        <p v-else-if="!preview.sources.length" class="dialog-note">这份资料没有可显示的正文。</p>
        <el-button v-if="preview.nextOffset != null && !preview.reading" @click="preview.loadMoreText()">{{ preview.textError ? '重试读取正文' : '加载更多正文' }}</el-button>
      </template>
    </template>
    <img v-else-if="preview?.kind === 'image'" class="preview-image" :src="preview.url" :alt="preview.name" />
    <p v-else-if="preview" class="dialog-note">{{ preview.note || '这种文件还不能在页面里直接看，可以下载后查看。' }}</p>
    <template #footer>
      <el-button v-if="preview?.kind === 'office-fallback'" @click="openPreview(preview.row)">重试原版预览</el-button>
      <el-button v-if="preview?.downloadable && !preview?.loading" class="btn-ghost" :disabled="busy" @click="download(preview.row)">下载原件</el-button>
      <el-button class="btn-ghost" @click="closePreview">关闭</el-button>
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

<style scoped>
.batch-toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; padding: 10px 14px; }
.batch-toolbar :deep(.el-button + .el-button) { margin-left: 0; }
.materials input[type='checkbox'] { accent-color: #171614; cursor: pointer; }
</style>
