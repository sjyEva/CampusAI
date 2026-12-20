<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  createChapter,
  createCourse,
  deleteChapter,
  deleteCourse,
  getCourse,
  getCourseManagement,
  listChapters,
  rotateJoinCode,
  updateChapter,
  updateCourse,
} from '../api/courses.js'
import { listCourseMaterials, uploadMaterial } from '../api/materials.js'
import PageHead from '../components/PageHead.vue'
import { useCourseLoader } from '../composables/courseLoader.js'
import { getToken, profile } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { toast } from '../utils/toast.js'
import { selectedMaterialFiles } from '../utils/materialFilePicker.js'

const router = useRouter()
const { visibleCourses, loading, error, load } = useCourseLoader(router)
const creating = ref(false)
const editing = ref(false)
const saving = ref(false)
const deleteTarget = ref(null)
const deleteError = ref('')
const chaptersOpen = ref(false)
const chapterLoading = ref(false)
const chapterError = ref('')
const chapterToDelete = ref(null)
const chapterDeleteError = ref('')
const chapterCourse = ref(null)
const chapters = ref([])
const chapterDrafts = ref({})
const newChapter = ref({ title: '', sortOrder: 0 })
const chapterFiles = ref([])
const chapterFileInput = ref(null)
let chapterRequest
const form = ref(blankCourse())
const materialCounts = ref({})
const chapterCounts = ref({})
const owners = ref({})
const invitations = ref({})
let countRequest = 0
let countController
onBeforeUnmount(() => {
  countRequest++
  countController?.abort()
  cancelChapterRequest()
})
const joinOpen = ref(false)
const joinCourse = ref(null)

watch(visibleCourses, () => {
  recount()
}, { immediate: true, deep: true })

function blankCourse() {
  return { courseCode: '', name: '', description: '', teacherUsername: 'teacher' }
}

function isAdmin() {
  return profile.value?.role === 'admin'
}

async function recount() {
  countController?.abort()
  countController = new AbortController()
  const { signal } = countController
  const request = ++countRequest
  const token = getToken()
  const materials = {}
  const chapterMap = {}
  const ownerMap = {}
  await Promise.all(visibleCourses.value.map(async (course) => {
    try {
      const result = await listCourseMaterials(token, course.id, signal)
      materials[course.id] = Array.isArray(result.data) ? result.data.length : 0
    } catch {
      materials[course.id] = '—'
    }
    try {
      const result = await listChapters(token, course.id, signal)
      chapterMap[course.id] = Array.isArray(result.data) ? result.data.length : 0
    } catch {
      chapterMap[course.id] = '—'
    }
    try {
      const result = await getCourseManagement(token, course.id, signal)
      if (request !== countRequest || token !== getToken()) return
      ownerMap[course.id] = result.data.teacherUsername
      invitations.value[course.id] = { code: result.data.joinCode }
    } catch {
      if (request !== countRequest || token !== getToken()) return
      invitations.value[course.id] = { error: true }
    }
  }))
  if (request !== countRequest || token !== getToken()) return
  materialCounts.value = materials
  chapterCounts.value = chapterMap
  owners.value = ownerMap
}

function ownerLabel(course) {
  if (isAdmin()) return owners.value[course.id] || '—'
  return profile.value?.userName || '—'
}

function cancelChapterRequest() {
  chapterRequest?.abort()
  chapterRequest = undefined
  chapterLoading.value = false
}

function rememberDrafts(list) {
  const drafts = {}
  for (const chapter of list) drafts[chapter.id] = { title: chapter.title, sortOrder: chapter.sortOrder }
  chapterDrafts.value = drafts
  newChapter.value = { title: '', sortOrder: Math.max(0, ...list.map(row => row.sortOrder)) + 1 }
}

function clearChapterFiles() {
  chapterFiles.value = []
  if (chapterFileInput.value) chapterFileInput.value.value = ''
}

function onChapterFiles(event) {
  for (const file of selectedMaterialFiles(event.target)) {
    if (!chapterFiles.value.some(old => old.name === file.name && old.size === file.size && old.lastModified === file.lastModified)) {
      chapterFiles.value.push(file)
    }
  }
  event.target.value = ''
}

async function openChapters(course) {
  clearChapterFiles()
  cancelChapterRequest()
  const request = new AbortController()
  chapterRequest = request
  const token = getToken()
  chaptersOpen.value = true
  chapterCourse.value = course
  chapters.value = []
  chapterError.value = ''
  chapterLoading.value = true
  try {
    const [detail, chapterList] = await Promise.all([
      getCourse(token, course.id, request.signal),
      listChapters(token, course.id, request.signal),
    ])
    if (chapterRequest !== request || token !== getToken()) return
    chapterCourse.value = detail.data
    chapters.value = chapterList.data || []
    rememberDrafts(chapters.value)
  } catch (err) {
    if (chapterRequest !== request || token !== getToken()) return
    if (await redirectIfUnauthorized(err, router, token)) return
    if (chapterRequest === request && token === getToken()) chapterError.value = err.message
  } finally {
    if (chapterRequest === request) cancelChapterRequest()
  }
}

async function reloadChapters({ preserveDrafts = false } = {}) {
  const course = chapterCourse.value
  if (!course) return
  const token = getToken()
  const chapterList = await listChapters(token, course.id)
  chapters.value = chapterList.data || []
  const titles = preserveDrafts ? { ...chapterDrafts.value } : null
  const newTitle = preserveDrafts ? newChapter.value.title : ''
  rememberDrafts(chapters.value)
  if (titles) {
    for (const row of chapters.value) {
      if (titles[row.id]) chapterDrafts.value[row.id].title = titles[row.id].title
    }
    newChapter.value.title = newTitle
  }
  chapterCounts.value[course.id] = chapters.value.length
}

function openCreate() {
  form.value = blankCourse()
  creating.value = true
}

async function submitCreate() {
  const token = getToken()
  saving.value = true
  try {
    await createCourse(token, {
      courseCode: form.value.courseCode.trim(),
      name: form.value.name.trim(),
      description: form.value.description.trim(),
      teacherUsername: form.value.teacherUsername.trim(),
    })
    creating.value = false
    toast('课程已创建')
    await load({ force: true })
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    toast(err.message || '创建失败')
  } finally {
    saving.value = false
  }
}

async function openEdit(course) {
  const token = getToken()
  saving.value = true
  try {
    const result = await getCourseManagement(token, course.id)
    form.value = {
      id: result.data.id,
      courseCode: result.data.courseCode,
      name: result.data.name,
      description: result.data.description || '',
      teacherUsername: result.data.teacherUsername || '',
    }
    editing.value = true
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    toast(err.message || '无法读取课程')
  } finally {
    saving.value = false
  }
}

async function submitEdit() {
  const token = getToken()
  saving.value = true
  try {
    const body = {
      courseCode: form.value.courseCode.trim(),
      name: form.value.name.trim(),
      description: form.value.description.trim(),
    }
    if (isAdmin()) body.teacherUsername = form.value.teacherUsername.trim()
    await updateCourse(token, form.value.id, body)
    editing.value = false
    toast('课程已保存')
    await load({ force: true })
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    toast(err.message || '保存失败')
  } finally {
    saving.value = false
  }
}

function openDelete(course) {
  deleteTarget.value = course
  deleteError.value = ''
}

function closeDelete() {
  if (!saving.value) deleteTarget.value = null
}

async function confirmDelete() {
  const course = deleteTarget.value
  if (!course || saving.value) return
  const token = getToken()
  saving.value = true
  deleteError.value = ''
  try {
    await deleteCourse(token, course.id)
    deleteTarget.value = null
    delete invitations.value[course.id]
    toast('课程已删除')
    await load({ force: true })
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    deleteError.value = err.message || '删除课程失败'
  } finally {
    saving.value = false
  }
}

async function confirmChapterDelete() {
  const course = chapterCourse.value
  const chapter = chapterToDelete.value
  if (!course || !chapter || saving.value) return
  const token = getToken()
  saving.value = true
  chapterDeleteError.value = ''
  try {
    await deleteChapter(token, course.id, chapter.id)
    if (token !== getToken()) return
    chapterToDelete.value = null
    chapters.value = chapters.value.filter(row => row.id !== chapter.id)
    delete chapterDrafts.value[chapter.id]
    chapterCounts.value[course.id] = chapters.value.length
    materialCounts.value[course.id] = '—'
    void recount()
    toast('章节已删除')
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    chapterDeleteError.value = err.message || '删除章节失败，请刷新后重试'
  } finally {
    saving.value = false
  }
}

async function saveChapter(chapter) {
  const draft = chapterDrafts.value[chapter.id]
  const course = chapterCourse.value
  if (!course || !draft?.title?.trim()) {
    toast('请填写章节标题')
    return
  }
  const token = getToken()
  saving.value = true
  try {
    await updateChapter(token, course.id, chapter.id, {
      title: draft.title.trim(),
      sortOrder: Number(draft.sortOrder),
    })
    toast('章节已保存')
    await reloadChapters()
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    toast(err.message || '章节保存失败')
  } finally {
    saving.value = false
  }
}

const uploadProgress = ref('')
const dragged = ref(null)
function startChapterDrag(event, index) {
  dragged.value = index
  event.dataTransfer.setData('text/plain', String(index))
  event.dataTransfer.effectAllowed = 'move'
}
async function moveChapter(from, to) {
  if (saving.value || from == null || from === to || to < 0 || to >= chapters.value.length) return
  const course = chapterCourse.value
  const token = getToken()
  const ordered = [...chapters.value]
  ordered.splice(to, 0, ...ordered.splice(from, 1))
  saving.value = true
  try {
    for (const [i, row] of ordered.entries()) {
      if (row.sortOrder !== i + 1) {
        await updateChapter(token, course.id, row.id, { sortOrder: i + 1 })
      }
    }
    toast('章节顺序已保存')
  } catch (error) {
    if (!await redirectIfUnauthorized(error, router, token)) toast('排序未全部完成：' + error.message)
  } finally {
    try { await reloadChapters({ preserveDrafts: true }) } catch (error) { toast(error.message || '无法重新读取章节顺序') }
    saving.value = false
    dragged.value = null
  }
}

async function addChapter() {
  if (saving.value) return
  const course = chapterCourse.value
  if (!course || !newChapter.value.title.trim()) {
    toast('请填写新章节标题')
    return
  }
  const files = chapterFiles.value
  const oversized = files.filter((file) => file.size === 0 || file.size > 10 * 1024 * 1024)
  if (oversized.length) {
    toast(`请选择不超过 10MB 的非空文件：${oversized.map((file) => file.name).join('、')}`)
    return
  }
  const token = getToken()
  saving.value = true
  try {
    const created = await createChapter(token, course.id, {
      title: newChapter.value.title.trim(),
      sortOrder: Number(newChapter.value.sortOrder),
    })
    const chapterId = created.data?.id
    const failed = []
    if (files.length && chapterId == null) {
      failed.push('没有拿到新章节编号，文件没有上传')
    }
    if (created.data?.id != null) {
      chapters.value.push(created.data)
      chapterDrafts.value[chapterId] = { title: created.data.title, sortOrder: created.data.sortOrder }
      newChapter.value = { title: '', sortOrder: created.data.sortOrder + 1 }
      chapterCounts.value[course.id] = chapters.value.length
    }
    for (const [i, file] of (chapterId == null ? [] : files).entries()) {
      uploadProgress.value = `章节已创建，正在上传 ${i + 1}/${files.length}：${file.name}`
      try {
        await uploadMaterial(token, course.id, file, chapterId)
        if (typeof materialCounts.value[course.id] === 'number') materialCounts.value[course.id]++
      } catch (err) {
        if (err.code === 401) throw err
        failed.push(`${file.name}：${err.message || '上传失败'}`)
      }
    }
    clearChapterFiles()
    if (failed.length) toast(`章节已添加。这些文件没有传上：${failed.join('；')}`)
    else if (files.length) toast(`章节已添加，并上传 ${files.length} 个文件`)
    else toast('章节已添加')

  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    toast(err.message || '章节添加失败')
  } finally {
    uploadProgress.value = ''
    saving.value = false
  }
}

function openJoin(course) {
  joinCourse.value = course
  joinOpen.value = true
}

async function copyCode(code) {
  try {
    await navigator.clipboard.writeText(code)
    toast('已复制加入码')
  } catch {
    toast('请选中页面中的加入码手动复制')
  }
}

async function makeJoinCode() {
  const course = joinCourse.value
  if (!course) return
  const token = getToken()
  saving.value = true
  try {
    const result = await rotateJoinCode(token, course.id)
    invitations.value[course.id] = { code: result.data.joinCode }
    joinOpen.value = false
    toast('已生成新的加入码，旧码随即失效')
  } catch (err) {
    if (await redirectIfUnauthorized(err, router, token)) return
    toast(err.message || '无法生成加入码')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="desk-page">
  <PageHead title="课程与章节" en="Courses" description="管理员可建课并指定教师。负责教师维护自己课程的章节和加入码。">
    <el-button v-if="isAdmin()" type="primary" @click="openCreate">新建课程</el-button>
  </PageHead>
  <p v-if="loading" class="foot">正在读取课程范围…</p>
  <div v-else-if="error" class="foot">
    <p class="error" role="alert">{{ error }}</p>
    <el-button class="btn-ghost" @click="load">重新加载</el-button>
  </div>
  <div v-else class="sheet">
  <table class="data course-list">
    <thead>
      <tr><th>课程</th><th>编号</th><th>负责人</th><th>章节</th><th>资料</th><th>加入码</th><th>操作</th></tr>
    </thead>
    <tbody>
      <tr v-if="visibleCourses.length === 0">
        <td colspan="7">当前账号在此范围内没有可见课程。</td>
      </tr>
      <tr v-for="course in visibleCourses" :key="course.id">
        <td :title="course.name">{{ course.name }}</td>
        <td :title="course.courseCode">{{ course.courseCode }}</td>
        <td :title="ownerLabel(course)">{{ ownerLabel(course) }}</td>
        <td>{{ chapterCounts[course.id] ?? '—' }}</td>
        <td>{{ materialCounts[course.id] ?? '—' }}</td>
        <td>
          <template v-if="invitations[course.id]?.code">
            <span class="join-code">
              <code>{{ invitations[course.id].code }}</code>
              <button class="icon-copy" type="button" aria-label="复制加入码" title="复制加入码" @click="copyCode(invitations[course.id].code)">
                <svg viewBox="0 0 16 16" aria-hidden="true">
                  <rect x="5.5" y="5.5" width="8" height="8" rx="1.2" fill="none" stroke="currentColor" stroke-width="1.2" />
                  <path d="M10.5 5.5V3.2A1.2 1.2 0 0 0 9.3 2H3.2A1.2 1.2 0 0 0 2 3.2v6.1a1.2 1.2 0 0 0 1.2 1.2H5.5" fill="none" stroke="currentColor" stroke-width="1.2" />
                </svg>
              </button>
            </span>
          </template>
          <button v-else-if="invitations[course.id]?.error" class="link" type="button" @click="recount">重新读取</button>
          <span v-else>{{ invitations[course.id] ? '尚未生成' : '读取中…' }}</span>
        </td>
        <td class="row-actions">
          <button class="link" type="button" @click="openChapters(course)">章节</button>
          <button class="link" type="button" :disabled="saving" @click="openEdit(course)">编辑</button>
          <button class="link" type="button" :disabled="saving || !invitations[course.id] || invitations[course.id].error" @click="openJoin(course)">{{ invitations[course.id]?.code ? '重置加入码' : '生成加入码' }}</button>
          <button class="link danger" type="button" :disabled="saving" @click="openDelete(course)">删除</button>
        </td>
      </tr>
    </tbody>
  </table>
  </div>
  <p class="foot">课程、章节、负责教师和加入码都写入后端。教师只能改自己负责的课。添加章节时可以同时上传本章资料。</p>

  <el-dialog
    :model-value="Boolean(deleteTarget)"
    title="删除课程"
    width="480px"
    class="glass-dialog"
    align-center
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    :show-close="!saving"
    @update:model-value="closeDelete"
  >
    <p class="dialog-note">确定删除「{{ deleteTarget?.name }}」吗？章节、资料、选课和其他课程记录会一并删除，加入码将失效。此操作无法撤销。</p>
    <p v-if="deleteError" class="error" role="alert">{{ deleteError }}</p>
    <template #footer>
      <el-button class="btn-ghost" :disabled="saving" @click="closeDelete">取消</el-button>
      <el-button type="danger" :loading="saving" @click="confirmDelete">确认删除</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="creating" title="新建课程" width="480px" class="glass-dialog" align-center>
    <p class="dialog-note">课程编号不能与已有课程重复。负责教师必须是已有教师账号。</p>
    <div class="field"><label>课程名称</label><el-input v-model="form.name" placeholder="例如：数据库系统" /></div>
    <div class="field"><label>课程编号</label><el-input v-model="form.courseCode" placeholder="DB2026" /></div>
    <div class="field"><label>简介</label><el-input v-model="form.description" type="textarea" /></div>
    <div class="field"><label>负责教师账号</label><el-input v-model="form.teacherUsername" placeholder="teacher" /></div>
    <template #footer>
      <el-button class="btn-ghost" @click="creating = false">取消</el-button>
      <el-button type="primary" :disabled="saving" @click="submitCreate">创建</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="editing" title="编辑课程" width="480px" class="glass-dialog" align-center>
    <div class="field"><label>课程名称</label><el-input v-model="form.name" /></div>
    <div class="field"><label>课程编号</label><el-input v-model="form.courseCode" /></div>
    <div class="field"><label>简介</label><el-input v-model="form.description" type="textarea" /></div>
    <div v-if="isAdmin()" class="field"><label>负责教师账号</label><el-input v-model="form.teacherUsername" /></div>
    <template #footer>
      <el-button class="btn-ghost" @click="editing = false">取消</el-button>
      <el-button type="primary" :disabled="saving" @click="submitEdit">保存</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="chaptersOpen" @close="cancelChapterRequest" :title="`章节 · ${chapterCourse?.name || '课程'}`" width="560px" class="glass-dialog" align-center>
    <p v-if="chapterLoading" class="dialog-note">正在读取课程章节…</p>
    <p v-else-if="chapterError" class="error" role="alert">{{ chapterError }}</p>
    <template v-else-if="chapterCourse">
      <p class="dialog-note">{{ chapterCourse.courseCode }}。{{ chapterCourse.description || '暂无简介' }}</p>
      <p v-if="chapters.length === 0" class="dialog-note">本课程暂无章节。</p>
      <table v-else>
        <thead><tr><th>顺序</th><th>章节</th><th></th></tr></thead>
        <tbody>
          <tr v-for="(chapter, index) in chapters" :key="chapter.id" @dragover.prevent @drop.prevent="moveChapter(dragged, index)">
            <td><span :draggable="!saving" @dragstart="startChapterDrag($event, index)" @dragend="dragged = null" title="拖动调整顺序">☰ {{ index + 1 }}</span></td>
            <td><el-input v-model="chapterDrafts[chapter.id].title" /></td>
            <td><div class="chapter-actions"><button class="link" type="button" :disabled="saving" @click="saveChapter(chapter)">保存</button>
              <button class="link" type="button" :disabled="saving || !index" @click="moveChapter(index, index-1)">上移</button>
              <button class="link" type="button" :disabled="saving || index === chapters.length-1" @click="moveChapter(index, index+1)">下移</button>
              <button class="link" type="button" :disabled="saving || !index" @click="moveChapter(index, 0)">置顶</button>
              <button class="link danger" type="button" :disabled="saving" :aria-label="`删除章节：${chapter.title}`"
                @click="chapterDeleteError = ''; chapterToDelete = chapter">删除</button></div></td>
          </tr>
        </tbody>
      </table>
      <div class="field"><label>新章节</label><el-input v-model="newChapter.title" placeholder="章节标题" /></div>

      <div class="field">
        <label>本章资料</label>
        <input :disabled="saving" ref="chapterFileInput" class="file-picker" type="file" multiple accept=".pdf,.docx,.txt,.ppt,.pptx,.xls,.xlsx" @change="onChapterFiles" />
        <p v-if="uploadProgress" role="status">{{ uploadProgress }}</p>
        <div v-for="(file,i) in chapterFiles" :key="i">{{ file.name }} <button class="text-btn" :disabled="saving" @click="chapterFiles.splice(i,1)">移除</button></div>
        <p class="dialog-note">可选。支持文本型 PDF、DOCX、TXT，以及 PPT、PPTX、XLS、XLSX，单个不超过 10MB。</p>
      </div>
    </template>
    <template #footer>
      <el-button class="btn-ghost" @click="chaptersOpen = false">关闭</el-button>
      <el-button v-if="chapterCourse && !chapterLoading" type="primary" :disabled="saving" @click="addChapter">添加章节</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="!!chapterToDelete" title="删除章节" width="min(420px, 92vw)" align-center
    class="glass-dialog" :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving"
    @close="chapterToDelete = null">
    <p class="dialog-note">确定删除「{{ chapterCourse?.name }}」中的「{{ chapterToDelete?.title }}」吗？</p>
    <p class="dialog-note">本章的全部资料和题库题目将一并删除，无法撤销。学生已有的练习记录会保留。</p>
    <p v-if="chapterDeleteError" class="error" role="alert">{{ chapterDeleteError }}</p>
    <template #footer>
      <el-button :disabled="saving" @click="chapterToDelete = null">取消</el-button>
      <el-button type="danger" :loading="saving" @click="confirmChapterDelete">确认删除</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="joinOpen" :title="`加入码 · ${joinCourse?.name || '课程'}`" width="480px" class="glass-dialog" align-center>
    <p class="dialog-note">学生用加入码选课。生成新码后，原来的码立即失效。</p>
    <template #footer>
      <el-button class="btn-ghost" @click="joinOpen = false">关闭</el-button>
      <el-button type="primary" :disabled="saving" @click="makeJoinCode">生成新码</el-button>
    </template>
  </el-dialog>
  </div>
</template>

<style scoped>
.chapter-actions { display: flex; flex-wrap: wrap; gap: 6px; }
.chapter-actions .link { margin: 0; padding-inline: 8px; font-size: 13px; white-space: nowrap; }
.chapter-actions .link:disabled { opacity: .45; cursor: default; }
</style>
