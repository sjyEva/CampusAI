<template>
  <view class="tour-spotlight">
    <view v-if="!cutout" class="tour-dim tour-whole" @tap.stop @touchmove.stop.prevent />
    <view v-for="(panel, index) in panels" :key="index" class="tour-dim" :style="panelPosition(panel, index)" @tap.stop @touchmove.stop.prevent />
    <view v-if="cutout" class="tour-cutout" :style="position(cutout)" />
    <view class="tour-prompt" :style="promptPosition">
      <view class="tour-prompt-copy" role="status">
        <view class="tour-caption">{{ title }} {{ step }} / {{ total }}</view>
        <view>{{ waitingForTarget ? '正在定位入口…' : hint }}</view>
      </view>
      <view class="tour-prompt-actions">
        <button v-if="continueLabel" class="study-text-btn tour-continue" :disabled="waitingForTarget"
          @tap.stop="$emit('continue')">{{ continueLabel }}</button>
        <button v-if="exitLabel" class="study-text-btn tour-skip" :aria-label="exitLabel === '跳过' ? '跳过引导' : '退出演练'"
          @tap.stop="$emit('skip')">{{ exitLabel }}</button>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed, getCurrentInstance, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { navigationMetrics } from '../utils/study-ui.js'
import { spotlightBounds, spotlightPanels, spotlightPromptTop } from '../utils/guide-layout.js'

const props = defineProps({
  target: { type: String, required: true },
  hint: { type: String, required: true },
  step: { type: Number, required: true },
  total: { type: Number, required: true },
  title: { type: String, default: '快速上手' },
  exitLabel: { type: String, default: '跳过' },
  keepClear: { type: String, default: '' },
  cueSlot: { type: String, default: '' },
  continueLabel: { type: String, default: '' },
  scrollPage: Boolean,
  scrollContainer: { type: String, default: '' }
})
const emit = defineEmits(['skip', 'continue', 'scroll-target'])
const instance = getCurrentInstance()
const owner = instance?.parent?.proxy
const self = instance?.proxy
const viewport = ref({ left: 0, top: 0, width: 0, height: 0 })
const safeTop = ref(0)
const safeBottom = ref(0)
const promptHeight = ref(64)
const cutout = ref(null)
const waitingForTarget = computed(() => !!props.exitLabel && !cutout.value)
const contentBounds = ref(null)
const slotBounds = ref(null)
let timer
let measurement = 0

const panels = computed(() => spotlightPanels(viewport.value, cutout.value))
const promptPosition = computed(() => ({ top: spotlightPromptTop({
  viewport: viewport.value, box: cutout.value, region: contentBounds.value, slot: slotBounds.value,
  promptHeight: promptHeight.value, safeTop: safeTop.value, safeBottom: safeBottom.value
}) + 'px' }))

function position(box) {
  return {
    left: box.left + 'px', top: box.top + 'px',
    width: Math.max(0, box.right - box.left) + 'px', height: Math.max(0, box.bottom - box.top) + 'px'
  }
}

function panelPosition(panel, index) {
  // Anchor to the actual fixed container edges. Some native window metrics exclude a safe
  // area, while a fixed element can still extend into it; numerical widths leave a strip.
  if (index === 0) return { top: '0', left: '0', right: '0', height: panel.bottom + 'px' }
  if (index === 1) return { top: panel.top + 'px', left: '0', right: '0', bottom: '0' }
  const height = Math.max(0, panel.bottom - panel.top) + 'px'
  if (index === 2) return { top: panel.top + 'px', left: '0', width: panel.right + 'px', height }
  return { top: panel.top + 'px', left: panel.left + 'px', right: '0', height }
}

function measure(id, attempt, scrolled = false) {
  if (id !== measurement) return
  const info = uni.getWindowInfo?.() ?? uni.getSystemInfoSync()
  const metrics = navigationMetrics()
  const root = uni.createSelectorQuery()
  if (self) root.in(self)
  root.select('.tour-spotlight').boundingClientRect()
  root.select('.tour-prompt').boundingClientRect()
  root.exec(([overlay, prompt]) => {
    if (id !== measurement) return
    if (overlay?.width && overlay.height) {
      viewport.value = { left: overlay.left, top: overlay.top, width: overlay.width, height: overlay.height }
    } else {
      viewport.value = { left: 0, top: 0, width: info.windowWidth || 0, height: info.windowHeight || 0 }
    }
    safeTop.value = Math.max(8, metrics.status + metrics.rowHeight + 8 - viewport.value.top)
    // #ifdef H5
    safeTop.value = metrics.rowHeight + 8
    // #endif
    const inset = info.safeAreaInsets?.bottom ?? (info.safeArea ? info.screenHeight - info.safeArea.bottom : 0)
    safeBottom.value = Number.isFinite(inset) ? Math.max(0, inset) : 0
    if (prompt?.height) promptHeight.value = prompt.height
    measureTarget(id, attempt, scrolled)
  })
}

function measureTarget(id, attempt, scrolled) {
  const frame = viewport.value
  const nodes = uni.createSelectorQuery()
  if (owner) nodes.in(owner)
  nodes.select(props.target).boundingClientRect()
  nodes.selectViewport().scrollOffset()
  if (props.scrollContainer) nodes.select(props.scrollContainer).scrollOffset()
  if (props.keepClear) nodes.select(props.keepClear).boundingClientRect()
  if (props.cueSlot) nodes.select(props.cueSlot).boundingClientRect()
  nodes.exec(([target, page, ...regions]) => {
    if (id !== measurement) return
    const targetTop = (target?.top ?? 0) - frame.top
    const targetBottom = (target?.bottom ?? 0) - frame.top
    const container = props.scrollContainer ? regions.shift() : null
    // #ifdef H5
    page = document.querySelector('uni-page') || page
    // #endif
    const scroll = container || (props.scrollPage ? page : null)
    if (!scrolled && target?.height && Number.isFinite(scroll?.scrollTop) &&
        (targetTop < safeTop.value || targetBottom > frame.height - safeBottom.value - 12)) {
      const scrollTop = Math.max(0, scroll.scrollTop + targetTop - safeTop.value)
      const remeasure = () => { if (id === measurement) timer = setTimeout(() => measure(id, attempt, true), 100) }
      if (container) {
        emit('scroll-target', scrollTop)
        remeasure()
      } else {
        // #ifdef H5
        page.scrollTop = scrollTop
        remeasure()
        // #endif
        // #ifndef H5
        uni.pageScrollTo({ scrollTop, duration: 0, complete: remeasure })
        // #endif
      }
      return
    }
    const bounds = spotlightBounds(target, frame)
    if (bounds) {
      cutout.value = bounds
      const region = props.keepClear ? regions[0] : null
      const slot = props.cueSlot ? regions[props.keepClear ? 1 : 0] : null
      contentBounds.value = region?.height ? { top: region.top - frame.top, bottom: region.bottom - frame.top } : null
      slotBounds.value = slot?.height ? { top: slot.top - frame.top } : null
      void nextTick(() => {
        const query = uni.createSelectorQuery()
        if (self) query.in(self)
        query.select('.tour-prompt').boundingClientRect(rect => {
          if (id === measurement && rect?.height) promptHeight.value = rect.height
        }).exec()
      })
    } else if (attempt < 8) {
      timer = setTimeout(() => measure(id, attempt + 1, scrolled), 70)
    }
  })
}

async function locate() {
  const id = ++measurement
  clearTimeout(timer)
  cutout.value = null
  contentBounds.value = null
  slotBounds.value = null
  await nextTick()
  if (id === measurement) measure(id, 0)
}

watch(() => [props.target, props.keepClear, props.cueSlot, props.continueLabel], locate, { flush: 'post' })
onMounted(() => {
  void locate()
  uni.onWindowResize?.(locate)
})
onUnmounted(() => {
  measurement++
  clearTimeout(timer)
  uni.offWindowResize?.(locate)
})
</script>
