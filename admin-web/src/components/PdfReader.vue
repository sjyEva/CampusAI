<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { GlobalWorkerOptions, PDFDataRangeTransport, getDocument } from 'pdfjs-dist/build/pdf.js'
import worker from 'pdfjs-dist/build/pdf.worker.min.js?url'
import { chunkSize } from '../api/materials.js'
import PdfPageCanvas from './PdfPageCanvas.vue'

GlobalWorkerOptions.workerSrc = worker
const props = defineProps({ loadRange: Function, file: Blob, continuous: Boolean })
const emit = defineEmits(['failure'])
const document = shallowRef(null)
const scrollArea = ref(null)
const current = ref(1)
const visible = ref(new Set())
const ratios = ref({})
const defaultRatio = ref(1)
let task, observer
let stopped = false

const target = ref(1)
function jump() {
  const page = Number(target.value)
  if (!Number.isInteger(page) || page < 1 || page > document.value.numPages) return
  if (scrollArea.value) scrollArea.value.children[page - 1]?.scrollIntoView({ block: 'start' })
  else current.value = page
}

function stop() {
  if (stopped) return
  stopped = true
  observer?.disconnect()
  task?.destroy().catch(() => {})
}
onBeforeUnmount(stop)

function fail(error) {
  if (stopped) return
  stop()
  emit('failure', error)
}

async function rangeSource() {
  const { total, bytes } = await props.loadRange(0, chunkSize)
  const range = new PDFDataRangeTransport(total, bytes)
  const pending = new Set()
  range.requestDataRange = (begin, end) => {
    const key = `${begin}-${end}`
    if (stopped || pending.has(key)) return
    pending.add(key)
    props.loadRange(begin, end, total).then(result => {
      if (!stopped) range.onDataRange(begin, result.bytes)
    }).catch(fail).finally(() => pending.delete(key))
  }
  return { range, rangeChunkSize: chunkSize, disableStream: true, disableAutoFetch: true }
}

onMounted(async () => {
  try {
    const source = props.file ? { data: await props.file.arrayBuffer() } : await rangeSource()
    if (stopped) return
    task = getDocument({ ...source, isEvalSupported: false })
    const pdf = await task.promise
    if (stopped) return
    if (!props.file || props.continuous) {
      const first = await pdf.getPage(1)
      if (stopped) return
      const viewport = first.getViewport({ scale: 1 })
      defaultRatio.value = viewport.width / viewport.height
    }
    document.value = pdf
    if (props.file && !props.continuous) return
    await nextTick()
    if (stopped) return
    observer = new IntersectionObserver(entries => {
      for (const entry of entries) {
        const number = Number(entry.target.dataset.page)
        if (entry.isIntersecting) visible.value.add(number)
        else visible.value.delete(number)
      }
    }, { root: scrollArea.value, rootMargin: '200px 0px' })
    for (const page of scrollArea.value.children) observer.observe(page)
  } catch (error) {
    fail(error)
  }
})
</script>

<template>
  <form v-if="document" class="page-jump" @submit.prevent="jump">
    <label>跳至 <input v-model="target" aria-label="跳转页码" type="number" required min="1" :max="document.numPages" class="page-input"> / {{ document.numPages }} 页</label>
    <button class="link" type="submit">跳转</button>
  </form>
  <p v-if="!document" role="status">正在读取…</p>
  <div v-else-if="file && !continuous" class="slides">
    <div class="slide-controls">
      <el-button :disabled="current <= 1" @click="current--">上一张</el-button>
      <span aria-live="polite">第 {{ current }} / {{ document.numPages }} 张</span>
      <el-button :disabled="current >= document.numPages" @click="current++">下一张</el-button>
    </div>
    <PdfPageCanvas :key="current" :document="document" :number="current" @failure="fail" />
  </div>
  <div v-else ref="scrollArea" class="pdf-scroll" role="region" tabindex="0" aria-label="PDF 正文">
    <div v-for="number in document.numPages" :key="number" :data-page="number" class="pdf-page"
      :style="{ aspectRatio: ratios[number] || defaultRatio }">
      <PdfPageCanvas v-if="visible.has(number)" :document="document" :number="number"
        @ratio="ratios[number] = $event" @failure="fail" />
    </div>
  </div>
</template>

<style scoped>
.page-jump, .page-jump label, .slide-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.page-jump { margin: 8px 0 16px; }
.page-input { width: 5em; padding: 4px 8px; border: 1px solid #aaa49b; border-radius: 6px; }
.slide-controls { justify-content: center; margin-bottom: 14px; }
.slides { text-align: center }
.slide-controls :deep(.el-button + .el-button) { margin-left: 0; }
.slides canvas { margin-top: 12px; max-width: 100%; max-height: 62vh }
.pdf-scroll { height: 68vh; overflow: auto; overscroll-behavior: contain; background: #eee }
.pdf-page { position: relative; background: white }
.pdf-page + .pdf-page { margin-top: 8px }
.pdf-page canvas { position: absolute; inset: 0; width: 100%; height: 100% }
</style>
