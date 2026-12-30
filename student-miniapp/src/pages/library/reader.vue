<template>
  <!-- #ifdef MP-WEIXIN -->
  <StudyHeader back reader title="资料预览" :show-profile="false" :before-back="backWithinReader"
    :fallback="readerFallback" />
  <!-- #endif -->
  <view ref="readerRoot" class="study-page study-reader" :class="{ 'with-assistant': course, 'chat-visible': chatVisible }">
    <view v-if="guidedPreview" class="guide-reader-return">
      <text class="study-small">可以先阅读这份资料</text>
      <button class="study-text-btn guide-home-button" @tap="returnToGuideHome">返回首页</button>
    </view>
    <view v-if="loading && !entry" class="study-note">正在打开资料…</view>
    <view v-if="rechecking" class="study-note">正在核对资料版本…</view>
    <view v-if="retryError" class="study-section study-stack">
      <view class="study-error" role="alert">{{ retryError }}</view>
      <view v-if="entry" class="study-small">连接恢复后可以从原位置继续阅读。</view>
      <button class="study-btn is-primary retry-reading" @tap="retryReading">重试加载</button>
    </view>
    <view v-else-if="error" class="study-error" role="alert">{{ error }}</view>
    <template v-else-if="entry">
      <view class="study-section study-stack">
        <view class="study-heading">{{ entry.name }}</view>
        <view class="study-small">{{ entry.courseName || '未归入课程' }} · {{ entry.location || entry.category }}</view>
        <view class="study-actions">
          <button class="study-btn is-primary" :disabled="fileBusy || !readable" @tap="withOriginal(true)">下载原件</button>
          <button v-if="!pdfMode && !isTextFile(entry.filename)" class="study-btn" :disabled="fileBusy || !readable" @tap="withOriginal(false)">打开原文件</button>
          <button v-if="entry.origin === 'personal'" class="study-btn" @tap="editEntry(entry)">编辑</button>
          <button class="study-btn" :aria-pressed="favorited" :disabled="!readable || (entry.origin === 'live' && (favoriteState.loading || favoriteState.saving))"
            @tap="toggleFavorite">{{ favorited ? '已收藏' : '收藏' }}</button>
        </view>
        <view v-if="fileError" class="study-error">{{ fileError }}</view>
      </view>
      <view v-if="citation" v-show="readable && (!pdfFallback || previewBatches.length)" class="study-section citation">
        <view class="study-caption">{{ sourceLocation(citation) }} · 原文片段</view>
        <view v-if="!citationInText" class="study-text" :class="{ 'txt-body': txtMode }">{{ citation.text }}</view>
      </view>
      <view v-if="citationError" v-show="readable" class="study-note">{{ citationError }}</view>
      <view v-if="pdfMode" v-show="readable" class="study-section study-stack">
        <PageJump v-if="pdfTotal > 1" :page="page + 1" :total="pdfTotal" :pending="pdfPending" @change="goToPage" />
        <image v-if="pdfSrc" :src="pdfSrc" class="document-page" mode="widthFix" :aria-label="'PDF 第 ' + (page + 1) + ' 页'"
          @error="fallbackToText" />
        <view v-if="pdfPending || !pdfSrc" class="study-note">正在加载中</view>
        <view v-if="pdfPageError" class="study-stack">
          <view class="study-error" role="alert">{{ pdfPageError }}</view>
          <view class="study-actions">
            <button class="study-btn" :disabled="pdfPending" @tap="loadPdf(failedPdfPage)">重试该页</button>
            <button class="study-btn" :disabled="pdfPending" @tap="fallbackToText">读取正文</button>
          </view>
        </view>
      </view>
      <view v-else-if="slides.length" v-show="readable" class="study-section study-stack">
        <PageJump v-if="slides.length > 1" :page="page + 1" :total="slides.length" @change="goToPage" />
        <image v-if="slides[page].image" class="document-page" :src="slides[page].image" mode="widthFix" />
        <view v-else class="document-page demo-paper">
          <text class="demo-paper-text" selectable>{{ slides[page].text }}</text>
        </view>
      </view>
      <view v-else-if="entry.origin === 'live'" v-show="readable && showLivePreview" class="study-section study-stack">
        <view class="study-subtitle">内容预览</view>
        <view v-if="spreadsheetMode" class="study-note">按工作表和单元格位置展示已解析内容，左右滑动查看列，完整格式可下载原件。</view>
        <view v-if="pdfFallback" class="study-note">版式预览暂不可用，可阅读提取的正文。</view>
        <button v-if="previewBatches[0]?.offset > 0" class="study-text-btn read-from-start" :disabled="previewPending"
          @tap="readFromStart">从头阅读</button>
        <view v-if="txtMode" class="study-text txt-body">
          <text v-for="batch in txtBatches" :key="batch.offset" class="txt-page"><text
            v-for="part in batch.parts" :key="part.chunkId" class="txt-part"
            :class="{ 'txt-cited': citation && citation.chunkId === part.chunkId }">{{ part.text }}</text></text>
        </view>
        <view v-else v-for="batch in displayBatches" :key="batch.offset" class="preview-batch study-stack">
          <SpreadsheetPreview v-if="spreadsheetMode" :sources="batch.sources" />
          <template v-else>
            <view v-for="source in batch.visibleSources" :key="source.chunkId" class="preview-text">
              <view class="study-caption">{{ sourceLocation(source) }}</view>
              <view class="study-text">{{ source.text }}</view>
            </view>
          </template>
        </view>
        <view v-if="previewError" class="study-error" role="alert">{{ previewError }}</view>
        <button v-if="nextOffset !== null" class="study-btn" :disabled="previewPending" @tap="loadMore">{{ previewPending ? '正在读取…' : previewError ? '重试预览' : '继续阅读' }}</button>
        <view v-else-if="!citation && !previewPending && !hasPreviewText" class="study-note">暂无可展示的内容，可打开原文件。</view>
      </view>
      <view v-else-if="isTextFile(entry.filename)" class="study-section">
        <view class="study-text">{{ entry.text || '文件内容为空' }}</view>
        <view v-if="entry.kind === 'file' && !entry.editableText && entry.text" class="study-note">此处展示文档开头，全文可下载查看。</view>
      </view>
      <view v-else class="study-section study-note">可使用顶部的「打开原文件」查看文档版式。</view>
    </template>
  </view>
  <view v-if="session && course && entry" v-show="readable">
    <CourseAssistant ref="assistant" :session="session" :course="course" :context="'正在阅读：' + entry.name"
      :active="pageActive && readable" :source-epoch="sourceEpoch" @expanded="chatVisible = $event" />
  </view>
</template>

<script setup>
import { computed, nextTick, ref, shallowRef } from 'vue'
import { onHide, onLoad, onPageScroll, onShow, onUnload } from '@dcloudio/uni-app'
import CourseAssistant from '../../components/CourseAssistant.vue'
import PageJump from '../../components/PageJump.vue'
import SpreadsheetPreview from '../../components/SpreadsheetPreview.vue'
// #ifdef MP-WEIXIN
import StudyHeader from '../../components/StudyHeader.vue'
// #endif
import { courseFavoriteState, refreshCourseFavorites, saveStudyFavorite, studyFavorites } from '../../api/favorites.js'
import { studentSession } from '../../api/session.js'
import { sourceLocation, studyCourse, studyMaterial, studyPreview, studySource } from '../../api/study.js'
import { demoPreview, hasPdfPreview, originalFile, pdfPage } from './reader-files.js'
import {
  entryKey, forgetReadingProgress, getWorkspace, readingProgress, sameReadingMaterial, saveReadingProgress
} from '../../api/workspace.js'
import { getToken } from '../../utils/auth.js'
import { exportOriginal, extensionOf, forgetFile, isTextFile, newId, openOriginal } from '../../utils/files.js'
import { editEntry, returnToStudyHome, tell } from '../../utils/study-ui.js'
import { citationPage } from '../../utils/reading.js'

const session = shallowRef(null)
const course = shallowRef(null)
const entry = shallowRef(null)
const workspace = shallowRef(null)
const citation = shallowRef(null)
const citationError = ref('')
const page = ref(0)
const loading = ref(true)
const rechecking = ref(false)
const error = ref('')
const retryError = ref('')
const fileError = ref('')
const fileBusy = ref(false)
const pdfPending = ref(false)
const pdfFallback = ref(false)
const pdfSrc = ref('')
const pdfTotal = ref(0)
const pdfPageError = ref('')
const failedPdfPage = ref(1)
const assistant = ref(null)
const chatVisible = ref(false)
const pageActive = ref(true)
const sourceEpoch = ref(0)
const previewPending = ref(false)
const openEventId = newId()
const previewError = ref('')
const previewBatches = shallowRef([])
const txtMode = computed(() => extensionOf(entry.value?.filename) === 'txt')
const citationInText = computed(() => txtMode.value && citation.value &&
  previewBatches.value.some(batch => batch.sources.some(source => source.chunkId === citation.value.chunkId)))
const txtBatches = computed(() => {
  // A page can start mid-line. Only insert breaks for physical line gaps.
  let previous = previewBatches.value[0]?.offset === 0 ? 1 : null
  return previewBatches.value.map(batch => ({
    offset: batch.offset,
    parts: batch.sources.map(source => {
      const gap = previous == null ? 0 : Math.max(0, source.paragraphStart - previous)
      previous = source.paragraphEnd
      return { chunkId: source.chunkId, text: '\n'.repeat(gap) + source.text }
    })
  }))
})
const displayBatches = computed(() => previewBatches.value.map(batch => ({
  ...batch, visibleSources: batch.sources.filter(source => source.chunkId !== citation.value?.chunkId)
})))
const nextOffset = ref(0)
const hasPreviewText = computed(() => previewBatches.value.some(batch => batch.sources.length))
const showLivePreview = computed(() => pdfFallback.value || !citation.value || hasPreviewText.value ||
  previewError.value || nextOffset.value !== null || previewBatches.value[0]?.offset > 0)
const guidedPreview = ref(false)
let alive = true
let route = {}
let scrollTop = 0
let recheckTop = null
let pendingPosition = null
let batchPositions = []
let pdfSequence = 0
let pdfPath = ''
let pdfTask
let requestedPdfNumber = null
let resumePdfNumber = null
let previewTask
let previewSequence = 0
let resumePreview = false
const ownedFiles = new Set()
const inaccessibleCodes = [401, 403, 404, 409, 410]
const readable = computed(() => !!entry.value && !loading.value && !rechecking.value && !error.value && !retryError.value)
const pdfMode = computed(() => !pdfFallback.value && entry.value && hasPdfPreview(entry.value))
const spreadsheetMode = computed(() => entry.value?.origin === 'live' && ['xls', 'xlsx'].includes(extensionOf(entry.value.filename)))
const readerFallback = computed(() => course.value ? '/pages/courses/detail?id=' + encodeURIComponent(course.value.id) : undefined)
const slides = computed(() => entry.value?.origin === 'demo' ? demoPreview(entry.value) : [])
const favoriteState = computed(() => courseFavoriteState(session.value))
const favorited = computed(() => entry.value != null && studyFavorites(session.value, workspace.value)
  .some(item => entryKey(item) === entryKey(entry.value)))

onLoad(options => {
  route = options || {}
  guidedPreview.value = route.quickStart === '1'
  void openEntry()
})

function returnToGuideHome() {
  returnToStudyHome()
}

function backWithinReader() { return !!assistant.value?.back() }

async function openEntry() {
  loading.value = true
  retryError.value = ''
  error.value = ''
  citationError.value = ''
  pdfFallback.value = false
  const { id, origin, courseId, chunk, resume } = route
  const version = Number(route.version)
  let citationReady
  try {
    session.value = await studentSession()
    workspace.value = getWorkspace(session.value)
    if (origin === 'personal') {
      entry.value = workspace.value.library.find(item => item.id === id)
      if (!entry.value) throw new Error('个人资料不存在')
      void loadPersonalCourse(entry.value)
    } else {
      if (!id || !Number.isSafeInteger(version) || version < 1 || origin !== session.value.mode) {
        throw new Error('请从当前课程打开资料')
      }
      const [loadedCourse, material] = await Promise.all([
        studyCourse(session.value, courseId), studyMaterial(session.value, { id: courseId, name: '' }, id, version)
      ])
      if (!alive) return
      if (material.origin === 'live' && sessionChanged()) throw new Error('登录状态已变化，请重新打开资料')
      course.value = loadedCourse
      const saved = readingProgress(workspace.value, courseId)
      const position = resume === '1' && !chunk && sameReadingMaterial(saved, material) ? saved : null
      entry.value = { ...material, courseName: loadedCourse.name }
      page.value = nonNegativeInteger(position?.page)
      if (!pdfMode.value) page.value = Math.min(page.value, Math.max(0, slides.value.length - 1))
      pendingPosition = pdfMode.value ? null : position
      nextOffset.value = nonNegativeInteger(position?.offset)
      if (chunk) citationReady = loadCitation(entry.value, chunk)
    }
  } catch (failure) {
    if (failure.retryable && !sessionChanged()) retryError.value = failure.message
    else {
      if (!chunk) forgetUnavailable(failure, { id, origin, courseId, version })
      error.value = failure.message
    }
  } finally {
    loading.value = false
  }
  if (!readable.value) return
  if (entry.value.origin === 'live') void refreshCourseFavorites(session.value)
  if (pdfMode.value) {
    await citationReady
    if (alive) void loadPdf(page.value + 1)
  } else if (entry.value.origin === 'live') {
    void loadMore()
  } else if (pendingPosition) {
    const top = slides.value.length ? 0 : nonNegativeInteger(pendingPosition.scroll)
    pendingPosition = null
    await nextTick()
    if (alive) restoreScroll(top)
  }
}

async function loadPersonalCourse(item) {
  const linked = item.courseId ? await studyCourse(session.value, item.courseId).catch(() => null) : null
  if (alive && entry.value === item) course.value = linked
}

async function loadCitation(item, chunkId) {
  try {
    const source = await studySource(session.value, course.value, chunkId, { materialId: item.id, version: item.version })
    if (!alive || entry.value !== item || sessionChanged()) return
    citation.value = source
    if (pdfMode.value) page.value = citationPage(source) - 1
    else {
      const firstPage = citationPage(source) - 1
      page.value = Math.min(nonNegativeInteger(firstPage), Math.max(0, slides.value.length - 1))
    }
    await nextTick()
    measurePreview()
  } catch (failure) {
    if (alive && entry.value === item && !sessionChanged()) citationError.value = failure.message
  }
}

// #ifdef H5
const readerRoot = ref(null)
function readerPage() {
  return readerRoot.value?.$el?.closest('uni-page') || document.querySelector('uni-page')
}
function trackReading(event) {
  if (readable.value) scrollTop = event.target.scrollTop
}
onShow(() => nextTick(() => readerPage()?.addEventListener('scroll', trackReading)))
onHide(() => readerPage()?.removeEventListener('scroll', trackReading))
onUnload(() => readerPage()?.removeEventListener('scroll', trackReading))
// #endif

onPageScroll(event => {
  if (readable.value) scrollTop = event.scrollTop
})

onHide(() => {
  pageActive.value = false
  rememberPosition()
  if (session.value?.mode === 'live') {
    if (readable.value) recheckTop = scrollTop
    sourceEpoch.value++
    if (pdfPending.value) {
      resumePdfNumber = requestedPdfNumber
      cancelPdfRead()
    }
    if (previewPending.value) {
      resumePreview = true
      cancelPreviewRead()
    }
  }
})

onShow(async () => {
  pageActive.value = true
  if (!session.value) return
  workspace.value = getWorkspace(session.value)
  if (entry.value?.origin === 'live') {
    await recheckMaterial()
    return
  }
  if (entry.value?.origin !== 'personal') return
  const current = workspace.value.library.find(item => item.id === entry.value.id)
  if (!current) {
    invalidateMaterial(new Error('个人资料不存在'))
    return
  }
  const changedFile = entry.value.file !== current.file || entry.value.filename !== current.filename
  if (entry.value.courseId !== current.courseId) {
    course.value = null
  }
  if (changedFile) clearPdf()
  entry.value = current
  if (!course.value) void loadPersonalCourse(entry.value)
})
onUnload(() => {
  rememberPosition()
  alive = false
  clearPdf()
  cancelPreviewRead()
  for (const path of ownedFiles) void forgetFile(path)
})

function sessionChanged() {
  return session.value?.mode === 'live' && getToken() !== session.value.token
}

function forgetUnavailable(failure, item) {
  if (guidedPreview.value || item.origin !== 'live' || failure.code === 401 || !inaccessibleCodes.includes(failure.code) || sessionChanged()) return
  try { forgetReadingProgress(session.value, item) } catch { /* Reading history is optional. */ }
}

function invalidateMaterial(failure) {
  forgetUnavailable(failure, entry.value)
  clearPdf()
  cancelPreviewRead()
  resumePreview = false
  entry.value = null
  citation.value = null
  previewBatches.value = []
  nextOffset.value = null
  retryError.value = ''
  pendingPosition = null
  error.value = failure.message
}

function retryReading() {
  if (loading.value || rechecking.value) return
  if (entry.value) void recheckMaterial()
  else void openEntry()
}

async function recheckMaterial() {
  if (rechecking.value) return
  const item = entry.value
  recheckTop ??= scrollTop
  rechecking.value = true
  let restored = false
  try {
    if (sessionChanged()) throw new Error('登录状态已变化，请重新打开资料')
    await Promise.all([
      studyMaterial(session.value, course.value, item.id, item.version),
      citation.value ? studySource(session.value, course.value, citation.value.chunkId, { materialId: item.id, version: item.version }) : Promise.resolve()
    ])
    if (sessionChanged()) throw new Error('登录状态已变化，请重新打开资料')
    retryError.value = ''
    restored = true
  } catch (failure) {
    if (!alive || entry.value !== item) return
    if (failure.retryable && !sessionChanged()) retryError.value = failure.message
    else invalidateMaterial(failure)
  } finally {
    rechecking.value = false
  }
  if (!restored || !alive || entry.value !== item) return
  await nextTick()
  if (!alive || !readable.value || entry.value !== item) return
  restoreScroll(recheckTop)
  recheckTop = null
  measurePreview()
  if (pdfMode.value && (resumePdfNumber != null || !pdfSrc.value)) {
    void loadPdf(resumePdfNumber ?? page.value + 1)
  } else if (!pdfMode.value && (resumePreview || !previewBatches.value.length)) {
    resumePreview = false
    void loadMore()
  }
  void refreshCourseFavorites(session.value)
}

async function loadMore() {
  if (!pageActive.value || !readable.value || previewPending.value || nextOffset.value === null) return
  const item = entry.value
  const offset = nextOffset.value
  const sequence = ++previewSequence
  previewPending.value = true
  previewError.value = ''
  try {
    const eventId = !previewBatches.value.length || offset === 0 ? openEventId : undefined
    const result = await studyPreview(session.value, item, offset, eventId, task => { previewTask = task })
    if (!alive || sequence !== previewSequence || entry.value !== item) return
    if (sessionChanged()) {
      invalidateMaterial(new Error('登录状态已变化，请重新打开资料'))
      return
    }
    const previous = new Set(previewBatches.value.flatMap(batch => batch.sources.map(source => source.chunkId)))
    const sources = result.sources.filter(source => {
      if (!source.chunkId) return true
      if (previous.has(source.chunkId)) return false
      previous.add(source.chunkId)
      return true
    })
    previewBatches.value = [...previewBatches.value, { offset, sources }]
    nextOffset.value = result.nextOffset
    await nextTick()
    measurePreview()
  } catch (failure) {
    if (!alive || sequence !== previewSequence || entry.value !== item) return
    if (inaccessibleCodes.includes(failure.code)) invalidateMaterial(failure)
    else if (sessionChanged()) invalidateMaterial(new Error('登录状态已变化，请重新打开资料'))
    else previewError.value = failure.message
  }
  finally {
    if (sequence === previewSequence) {
      previewTask = null
      previewPending.value = false
    }
  }
}

function cancelPreviewRead() {
  previewSequence++
  previewTask?.abort?.()
  previewTask = null
  previewPending.value = false
}

function nonNegativeInteger(value) {
  return Number.isSafeInteger(value) && value >= 0 ? value : 0
}

function restoreScroll(top) {
  scrollTop = Math.round(Math.max(0, top))
  // #ifdef H5
  readerPage()?.scrollTo(0, scrollTop)
  // #endif
  // #ifndef H5
  uni.pageScrollTo({ scrollTop, duration: 0 })
  // #endif
}

function measurePreview() {
  if (!readable.value || !previewBatches.value.length) return
  const batches = previewBatches.value
  const query = uni.createSelectorQuery()
  query.selectAll(txtMode.value ? '.txt-page' : '.preview-batch').boundingClientRect()
  query.selectViewport().scrollOffset()
  query.exec(([blocks, viewport]) => {
    if (!alive || !readable.value || batches !== previewBatches.value || !viewport || blocks?.length !== batches.length) return
    let origin = viewport.scrollTop
    // #ifdef H5
    const container = readerPage()
    if (container) origin = container.scrollTop - container.getBoundingClientRect().top
    // #endif
    batchPositions = blocks.map((block, index) => ({ offset: batches[index].offset, top: origin + block.top }))
    if (pendingPosition) {
      const { top } = batchPositions[0]
      restoreScroll(top + nonNegativeInteger(pendingPosition.scroll))
      pendingPosition = null
    }
  })
}

function rememberPosition() {
  if (guidedPreview.value || !readable.value || pendingPosition || entry.value.origin === 'personal' || sessionChanged()) return
  const item = entry.value
  const batch = batchPositions.reduce((current, position) => position.top <= scrollTop + 1 ? position : current, batchPositions[0])
  if (item.origin === 'live' && !batch && !pdfSrc.value) return
  const offset = batch?.offset ?? 0
  const scroll = Math.max(0, Math.round(scrollTop - (batch?.top ?? 0)))
  const label = pdfMode.value ? 'PDF 第 ' + (page.value + 1) + ' 页' : slides.value[page.value]?.label || '上次预览位置'
  try {
    saveReadingProgress(session.value, item, { page: page.value, offset, scroll, location: label })
  } catch { /* A full local store should not interrupt reading. */ }
}

function goToPage(number) {
  if (pdfMode.value) {
    if (number >= 1 && number <= pdfTotal.value && number !== page.value + 1) void loadPdf(number)
    return
  }
  if (number < 1 || number > slides.value.length) return
  page.value = number - 1
  rememberPosition()
}

function readFromStart() {
  pendingPosition = null
  batchPositions = []
  previewBatches.value = []
  nextOffset.value = 0
  restoreScroll(0)
  void loadMore()
}

function releasePdfPage(path, source) {
  // #ifdef H5
  if (source) URL.revokeObjectURL(source)
  // #endif
  if (path) void forgetFile(path)
}

function clearPdf() {
  cancelPdfRead()
  resumePdfNumber = null
  releasePdfPage(pdfPath, pdfSrc.value)
  pdfPath = ''
  pdfSrc.value = ''
  pdfTotal.value = 0
  pdfPending.value = false
  pdfPageError.value = ''
}

function cancelPdfRead() {
  pdfSequence++
  pdfTask?.abort?.()
  pdfTask = null
  requestedPdfNumber = null
  pdfPending.value = false
}

function fallbackToText() {
  if (!pdfMode.value) return
  if (sessionChanged()) {
    invalidateMaterial(new Error('登录状态已变化，请重新打开资料'))
    return
  }
  clearPdf()
  pdfFallback.value = true
  page.value = 0
  restoreScroll(0)
  void loadMore()
}

async function loadPdf(number) {
  if (!pageActive.value || !readable.value || !pdfMode.value || pdfPending.value) return
  const sequence = ++pdfSequence
  resumePdfNumber = null
  requestedPdfNumber = number
  pdfPending.value = true
  pdfPageError.value = ''
  let path
  let url
  let retryAtStart = false
  try {
    const result = await pdfPage(entry.value, session.value, number, pdfSrc.value ? undefined : openEventId, task => { pdfTask = task })
    path = result.path
    url = result.src
    if (sequence !== pdfSequence) return
    if (sessionChanged()) {
      invalidateMaterial(new Error('登录状态已变化，请重新打开资料'))
      return
    }
    releasePdfPage(pdfPath, pdfSrc.value)
    pdfPath = path
    pdfSrc.value = url || path
    pdfTotal.value = result.total
    page.value = number - 1
    path = ''
    url = ''
    rememberPosition()
  } catch (failure) {
    if (sequence !== pdfSequence) return
    if (inaccessibleCodes.includes(failure.code)) invalidateMaterial(failure)
    else if (failure.code === 400 && number > 1 && !pdfSrc.value) retryAtStart = true
    else if (pdfSrc.value) {
      failedPdfPage.value = number
      pdfPageError.value = '第 ' + number + ' 页加载失败。' + failure.message
    } else fallbackToText()
  } finally {
    releasePdfPage(path, url)
    if (sequence === pdfSequence) {
      pdfTask = null
      requestedPdfNumber = null
      pdfPending.value = false
    }
  }
  if (retryAtStart && sequence === pdfSequence) void loadPdf(1)
}

async function toggleFavorite() {
  if (!readable.value) return
  try {
    const snapshot = await saveStudyFavorite(session.value, entry.value, !favorited.value)
    if (snapshot) workspace.value = snapshot
  } catch (failure) { tell(failure) }
}

async function withOriginal(download) {
  if (!readable.value || fileBusy.value) return
  const item = entry.value
  fileBusy.value = true
  fileError.value = ''
  try {
    const file = await originalFile(item, session.value)
    if (!alive || !readable.value || entry.value !== item) {
      if (file.owned) await forgetFile(file.path)
      return
    }
    if (file.owned) ownedFiles.add(file.path)
    await (download ? exportOriginal(file.path, item.filename) : openOriginal(file.path, item.filename))
  } catch (failure) {
    if (!alive || entry.value !== item) return
    if (item.origin === 'live' && inaccessibleCodes.includes(failure.code)) invalidateMaterial(failure)
    else if (failure.message !== '已取消选择') fileError.value = failure.message
  } finally {
    fileBusy.value = false
  }
}
</script>

<style scoped>
.study-reader .txt-body, .txt-body .txt-page, .txt-body .txt-part { white-space: pre-wrap; overflow-wrap: anywhere; }
.txt-cited { background: #fff0b8; }
.demo-paper { box-sizing: border-box; padding: 24px 18px; min-height: 360px; color: #282522; }
.demo-paper-text { font-size: 14px; line-height: 1.65; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
