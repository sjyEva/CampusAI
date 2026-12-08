<template>
  <view class="tour-spotlight">
    <view v-for="(panel, index) in panels" :key="index" class="tour-dim" :style="position(panel)" @tap.stop @touchmove.stop.prevent />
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
  scrollPage: Boolean
})
defineEmits(['skip', 'continue'])
const owner = getCurrentInstance()?.parent?.proxy
const { status, rowHeight } = navigationMetrics()
const viewport = ref({ width: 0, height: 0 })
const cutout = ref(null)
const waitingForTarget = computed(() => !!props.exitLabel && !cutout.value)
const contentBounds = ref(null)
const slotBounds = ref(null)
let timer
let measurement = 0

const panels = computed(() => {
  const { width, height } = viewport.value
  const box = cutout.value
  if (!box) return [{ left: 0, top: 0, right: width, bottom: height }]
  return [
    { left: 0, top: 0, right: width, bottom: box.top },
    { left: 0, top: box.bottom, right: width, bottom: height },
    { left: 0, top: box.top, right: box.left, bottom: box.bottom },
    { left: box.right, top: box.top, right: width, bottom: box.bottom }
  ]
})
const promptPosition = computed(() => {
  const box = cutout.value
  if (!box) return { top: status + rowHeight + 12 + 'px' }
  const { height } = viewport.value
  const safeTop = status + 8
  const gap = 8
  const promptSpace = 60
  const region = contentBounds.value || box
  const slot = slotBounds.value
  if (slot && slot.top + promptSpace <= region.top - gap) return { top: slot.top + 5 + 'px' }
  const above = region.top - gap
  const below = region.bottom + gap
  if (contentBounds.value && above >= safeTop + promptSpace) return { bottom: height - above + 'px' }
  if (below + promptSpace <= height - gap) return { top: below + 'px' }
  if (above >= safeTop + promptSpace) return { bottom: height - above + 'px' }
  if (box.top - gap >= safeTop + promptSpace) return { bottom: height - box.top + gap + 'px' }
  return { top: Math.max(safeTop, Math.min(box.bottom + gap, height - promptSpace - gap)) + 'px' }
})

function position(box) {
  return {
    left: box.left + 'px', top: box.top + 'px',
    width: Math.max(0, box.right - box.left) + 'px', height: Math.max(0, box.bottom - box.top) + 'px'
  }
}

function measure(id, attempt, scrolled = false) {
  if (id !== measurement) return
  const windowInfo = uni.getWindowInfo?.() ?? uni.getSystemInfoSync()
  const { windowWidth: width } = windowInfo
  let height = windowInfo.windowHeight
  // #ifdef H5
  height = window.innerHeight
  // #endif
  viewport.value = { width, height }
  const nodes = uni.createSelectorQuery()
  if (owner) nodes.in(owner)
  nodes.select(props.target).boundingClientRect()
  nodes.selectViewport().scrollOffset()
  if (props.keepClear) nodes.select(props.keepClear).boundingClientRect()
  if (props.cueSlot) nodes.select(props.cueSlot).boundingClientRect()
  nodes.exec(([target, page, ...regions]) => {
    if (id !== measurement) return
    let offset = 0
    // #ifdef H5
    // H5's selector coordinates exclude the native page header.
    offset = (uni.getWindowInfo?.() ?? uni.getSystemInfoSync()).windowTop || 0
    // #endif
    const top = status + rowHeight + 8 + offset
    const targetTop = (target?.top ?? 0) + offset
    const targetBottom = (target?.bottom ?? 0) + offset
    if (props.scrollPage && !scrolled && target?.height && page && (targetTop < top || targetBottom > height - 12)) {
      uni.pageScrollTo({
        scrollTop: Math.max(0, page.scrollTop + targetTop - top),
        duration: 0,
        complete: () => {
          if (id === measurement) timer = setTimeout(() => measure(id, attempt, true), 50)
        }
      })
      return
    }
    if (target?.width && target.height && target.right > 0 && target.left < width && targetBottom > 0 && targetTop < height) {
      cutout.value = {
        left: Math.max(0, target.left - 3), top: Math.max(0, targetTop - 3),
        right: Math.min(width, target.right + 3), bottom: Math.min(height, targetBottom + 3)
      }
      const region = props.keepClear ? regions[0] : null
      const slot = props.cueSlot ? regions[props.keepClear ? 1 : 0] : null
      contentBounds.value = region?.height ? { top: region.top + offset, bottom: region.bottom + offset } : null
      slotBounds.value = slot?.height ? { top: slot.top + offset } : null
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
