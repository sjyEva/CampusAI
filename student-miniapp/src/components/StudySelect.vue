<template>
  <view class="study-select">
    <button class="study-field study-picker study-select-trigger" :disabled="disabled || !options.length"
      :aria-label="label" :aria-expanded="opened" @tap="open">
      <text class="select-label">{{ label }}</text>
      <view class="select-current">
        <text class="select-value">{{ display(options[index]) }}</text>
        <view class="study-arrow" />
      </view>
    </button>
    <teleport v-if="opened" to="body" :disabled="localOverlay">
    <view class="study-select-overlay">
      <view class="study-select-shade" @tap.stop="close" @touchmove.stop.prevent />
      <view class="study-select-panel">
        <view class="study-select-head">
          <text class="study-heading">{{ label }}</text>
          <button class="study-text-btn" @tap="close">取消</button>
        </view>
        <scroll-view class="study-select-list" scroll-y :style="{ height: listHeight + 'px' }" :scroll-into-view="selectedAnchor">
          <button v-for="(option, position) in options" :id="'select-option-' + position" :key="position"
            class="study-select-option" :class="{ 'is-selected': position === index }"
            :aria-pressed="position === index" @tap="choose(position)">
            <text class="select-option-label">{{ display(option) }}</text>
            <text v-if="position === index" class="select-check" aria-hidden="true">✓</text>
          </button>
        </scroll-view>
      </view>
    </view>
    </teleport>
  </view>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  label: { type: String, required: true },
  options: { type: Array, required: true },
  labelKey: { type: String, default: '' },
  value: { type: Number, default: 0 },
  disabled: Boolean
})
const emit = defineEmits(['change'])
const opened = ref(false)
const selectedAnchor = ref('')
const listHeight = ref(260)
let localOverlay = true
// #ifdef MP-WEIXIN || H5
// Escape the drawer scroll view and cards with backdrop-filter, which contain fixed descendants.
localOverlay = false
// #endif
const index = computed(() => Math.max(0, Math.min(props.value, props.options.length - 1)))

function display(option) {
  return option == null ? '' : String(props.labelKey ? option[props.labelKey] ?? '' : option)
}

async function open() {
  if (props.disabled || !props.options.length) return
  const info = uni.getWindowInfo?.() ?? uni.getSystemInfoSync()
  let height = info.windowHeight
  // #ifdef H5
  height = document.body.clientHeight || height
  // #endif
  listHeight.value = Math.max(80, Math.min(Math.floor(height * .52), props.options.length * 60))
  selectedAnchor.value = ''
  opened.value = true
  await nextTick()
  selectedAnchor.value = 'select-option-' + index.value
}

function close() { opened.value = false }

function choose(position) {
  const option = props.options[position]
  if (option === undefined) return
  close()
  emit('change', { detail: { value: position }, option })
}

watch(() => props.disabled, value => { if (value) close() })
defineExpose({ close, isOpen: () => opened.value })
</script>

<style scoped>
.study-select { width: 100%; min-width: 0; }
.study-select-trigger { margin: 0; text-align: left; white-space: normal; font-weight: 400; color: var(--campus-ink); }
.study-select-trigger::after { border: 0; }
.select-label { flex: none; }
.select-current { flex: 1 1 auto; min-width: 0; display: flex; justify-content: flex-end; align-items: center; gap: 9px; }
.select-value { flex: 0 1 auto; min-width: 0; text-align: right; white-space: normal; word-break: break-all; overflow-wrap: anywhere; line-height: 1.5; }
.study-select-overlay { position: fixed; top: 0; right: 0; bottom: 0; left: 0; z-index: 65; }
.study-select-shade { position: absolute; top: 0; right: 0; bottom: 0; left: 0; background: var(--campus-overlay); }
.study-select-panel { position: absolute; right: 0; bottom: 0; left: 0; max-width: 480px; margin: 0 auto; box-sizing: border-box; padding: 8px 16px 14px; padding-bottom: calc(14px + env(safe-area-inset-bottom)); border-radius: 16px 16px 0 0; background: #f8f9fa; box-shadow: var(--campus-shadow); }
.study-select-head { display: flex; align-items: center; justify-content: space-between; border-bottom: 1px solid var(--campus-line-strong); }
.study-select-list { display: block; min-height: 48px; }
.study-select-option { display: flex; align-items: center; justify-content: space-between; gap: 10px; width: 100%; min-height: 48px; box-sizing: border-box; padding: 10px 8px; margin: 0; border-radius: 0; border-bottom: 1px solid var(--campus-line); background: transparent; color: var(--campus-ink); text-align: left; white-space: normal; font-size: 14px; line-height: 1.55; }
.study-select-option::after { border: 0; }
.study-select-option.is-selected { background: var(--campus-warm); }
.select-option-label { flex: 1; min-width: 0; word-break: break-all; overflow-wrap: anywhere; }
.select-check { flex: none; color: var(--campus-accent); font-weight: 700; }
</style>
