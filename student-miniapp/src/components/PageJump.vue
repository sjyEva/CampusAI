<template>
  <view class="page-jump study-stack">
    <view class="flip page-jump-controls">
      <button class="study-btn" :disabled="pending || page <= 1" @tap="move(page - 1)">
        <text class="page-jump-button-label" style="font-weight: normal !important;">上一页</text>
      </button>
      <text class="study-small">第 {{ page }} 页 / {{ total }}</text>
      <button class="study-btn" :disabled="pending || page >= total" @tap="move(page + 1)">
        <text class="page-jump-button-label" style="font-weight: normal !important;">下一页</text>
      </button>
    </view>
    <view class="page-jump-input-row">
      <text class="study-small page-jump-secondary-text">跳到第</text>
      <input v-model="draft" class="study-small page-jump-input page-jump-secondary-text" type="number" confirm-type="go"
        maxlength="6" :disabled="pending" aria-label="目标页码" @confirm="jump" />
      <text class="study-small page-jump-secondary-text">页</text>
      <button class="page-jump-button page-jump-secondary-text" :disabled="pending" @tap="jump">
        <text class="study-small page-jump-secondary-text">跳转</text>
      </button>
    </view>
    <view v-if="error" class="study-error" role="alert">{{ error }}</view>
  </view>
</template>

<script setup>
import { ref, watch } from 'vue'
import { parsePageNumber } from '../utils/reading.js'

const props = defineProps({ page: { type: Number, required: true }, total: { type: Number, required: true }, pending: Boolean })
const emit = defineEmits(['change'])
const draft = ref(String(props.page))
const error = ref('')
watch(() => props.page, value => { draft.value = String(value); error.value = '' })
watch(draft, () => { error.value = '' })

function move(number) {
  if (!props.pending && number >= 1 && number <= props.total && number !== props.page) emit('change', number)
}

function jump() {
  const number = parsePageNumber(draft.value, props.total)
  if (number === null) {
    error.value = '请输入 1 至 ' + props.total + ' 的整数页码'
    return
  }
  move(number)
}
</script>

<style scoped>
.page-jump { gap: 5px; }
.page-jump .page-jump-controls { gap: 6px; margin-bottom: 0 !important; }
.page-jump-input-row { display: flex; align-items: center; justify-content: center; gap: 5px; }
.page-jump .page-jump-input-row .page-jump-secondary-text {
  font-family: inherit !important;
  font-size: 11px !important;
  font-weight: 400 !important;
  color: #8a857c !important;
  margin: 0 !important;
  text-shadow: none;
}
.page-jump-input {
  box-sizing: border-box;
  flex: none;
  width: 44px;
  height: 28px;
  min-height: 28px;
  padding: 0 4px;
  border: 1px solid rgba(22, 21, 19, .12);
  border-radius: 6px;
  background: rgba(255, 255, 255, .75);
  text-align: center;
  line-height: 26px !important;
}
.page-jump .page-jump-controls .study-btn {
  font-size: 12px !important;
  font-weight: normal !important;
}
.page-jump-button-label {
  font-family: "PingFang SC", "Microsoft YaHei", "Noto Sans SC", system-ui, sans-serif;
  font-size: 12px !important;
  font-weight: normal !important;
  line-height: 1.35;
  text-shadow: none;
}
.page-jump-input-row .page-jump-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  flex: none;
  min-width: 44px;
  height: 28px;
  min-height: 28px;
  padding: 0 8px;
  border: 1px solid rgba(22, 21, 19, .12);
  border-radius: 6px;
  background: rgba(255, 255, 255, .75);
  line-height: 1.4;
}
.page-jump-button::after { border: 0; }
.page-jump-button[disabled] { opacity: .4; }
/* #ifdef H5 */
.page-jump-input :deep(.uni-input-wrapper),
.page-jump-input :deep(.uni-input-input) {
  height: 100% !important;
  min-height: 0 !important;
  padding: 0 !important;
  border: 0 !important;
  background: transparent !important;
  text-align: center;
  line-height: 26px !important;
  font-family: inherit !important;
  font-size: 11px !important;
  font-weight: 400 !important;
  color: #8a857c !important;
}
/* #endif */
</style>
