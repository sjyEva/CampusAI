<template>
  <scroll-view class="conversation" scroll-y :scroll-top="top">
    <view class="memory-box">
      <view v-if="memory.error" class="study-error" role="alert">{{ memory.error }}</view>
      <view v-if="!data && memory.busy" class="study-note">正在读取学习记忆…</view>
      <button v-else-if="!data" class="study-btn" @tap="memory.run('read')">重新读取学习记忆</button>
      <template v-else-if="edit">
        <view class="mem-row">
          <text class="mem-heading">{{ edit.id ? '修改记忆' : '添加记忆' }}</text>
          <button class="mem-link" :disabled="memory.busy" @tap="cancel">取消</button>
        </view>
        <view class="mem-kinds">
          <button v-for="item in kinds" :key="item.id" class="mem-pill" :class="{ chosen: item.id === edit.kind }"
            :aria-pressed="item.id === edit.kind" :disabled="memory.busy || !!edit.id" @tap="selectKind(item.id)">{{ item.label }}</button>
        </view>
        <picker v-if="edit.kind === 'exam'" mode="date" :start="today" :value="edit.text || today"
          :disabled="memory.busy" @change="edit.text = $event.detail.value">
          <view class="study-field mem-date">{{ edit.text || '选择考试日期' }}   ›</view>
        </picker>
        <input v-else-if="edit.kind === 'minutes'" v-model="edit.text" class="study-field" type="number" maxlength="3"
          :disabled="memory.busy" :placeholder="kind.hint" :aria-label="kind.label" />
        <textarea v-else v-model="edit.text" class="mem-text" :disabled="memory.busy" :maxlength="edit.kind === 'goal' ? 100 : 120"
          :placeholder="kind.hint" :aria-label="kind.label" />
        <view v-if="replaces(edit)" class="mem-info">保存后将替换当前的{{ label(edit) }}。</view>
        <view v-if="warning" class="study-error" role="alert">{{ warning }}</view>
        <button class="study-btn is-primary" :disabled="memory.busy" @tap="save">保存记忆</button>
      </template>
      <template v-else>
        <view class="mem-row">
          <text class="mem-heading">{{ data.enabled ? '本课记忆已开启' : data.items.length ? '本课记忆已暂停' : '本课记忆未开启' }}</text>
          <button class="mem-pill" :class="{ chosen: !data.enabled }" :disabled="memory.busy" @tap="toggle">
            {{ data.enabled ? '暂停' : data.items.length ? '恢复记忆' : '开启记忆' }}
          </button>
        </view>
        <view class="mem-info">开启后，助手会从你的新提问中提取建议，确认后才记住。记忆仅供本人使用，用于调整讲解和复习安排。暂停后保留记忆，停止使用和提取。</view>
        <view class="mem-info">课程管理者仍能查看原问答。清空记忆不会删除问答或练习记录。</view>
        <view v-if="data.enabled && memory.extracting" class="mem-info">正在整理记忆建议…</view>
        <view v-if="data.enabled && memory.suggestions.length" class="mem-section">
          <view class="mem-heading">待确认 · 来自你的提问</view>
          <view v-for="(item, i) in memory.suggestions" :key="i" class="mem-card">
            <view class="mem-label">{{ label(item) }}</view>
            <view class="mem-value">{{ display(item) }}</view>
            <view v-if="replaces(item)" class="mem-info">确认后将替换当前的{{ label(item) }}。</view>
            <view class="mem-row">
              <button class="mem-link" :disabled="memory.busy" @tap="memory.dismiss(item)">忽略</button>
              <button class="mem-pill chosen" :disabled="memory.busy" @tap="confirmSuggestion(item)">确认记住</button>
            </view>
          </view>
        </view>
        <view class="mem-row">
          <text class="mem-heading">已记住 · {{ data.items.length }}</text>
          <button v-if="data.enabled" class="mem-link" :disabled="memory.busy" @tap="start()">＋ 添加记忆</button>
        </view>
        <view v-if="data.enabled && !data.items.length" class="mem-info">试着添加复习目标、每日时长或考试日期，制定计划时会自动填入。</view>
        <view v-for="item in data.items" :key="item.id" class="mem-card">
          <view class="mem-row">
            <text class="mem-label">{{ label(item) }}</text>
            <text v-if="item.state === 'review'" class="mem-flag">待复习</text>
            <text v-if="item.state === 'verified'" class="mem-flag done">最近自测答对</text>
          </view>
          <view class="mem-value">{{ display(item) }}</view>
          <view class="mem-row">
            <text class="mem-info">{{ item.source }} · {{ localDate(item.updatedAt) }}</text>
            <button v-if="data.enabled" class="mem-link" :disabled="memory.busy" @tap="start(item)">修改</button>
            <button class="mem-link danger" :disabled="memory.busy" @tap="remove(item)">删除</button>
          </view>
        </view>
        <button v-if="data.items.length" class="mem-link danger" :disabled="memory.busy" @tap="remove()">清空本课记忆</button>
      </template>
    </view>
  </scroll-view>
</template>

<script setup>
import { computed, inject, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { dateText, kinds, memoryKey, memoryText } from '../api/memory.js'
import { localDate } from '../api/workspace.js'

defineOptions({ options: { virtualHost: true } })
const memory = inject(memoryKey)
const data = computed(() => memory.data)
const edit = ref(null)
const warning = ref('')
const top = ref(0)
const today = dateText()
const kind = computed(() => kinds.find(k => k.id === edit.value?.kind))
const label = item => kinds.find(k => k.id === item.kind)?.label
const display = item => item.text + (item.kind === 'minutes' ? ' 分钟' : '')
const replaces = item => !item.id && ['goal', 'minutes', 'exam'].includes(item.kind) &&
  data.value.items.some(existing => existing.kind === item.kind)
let alive = true
onBeforeUnmount(() => { alive = false })
watch(data, () => { if (!data.value?.enabled) cancel() })

function toggle() {
  void memory.run(data.value.enabled ? 'pause' : 'enable')
}

function selectKind(id) {
  if (edit.value.id || id === edit.value.kind) return
  warning.value = ''
  edit.value = { kind: id, text: '' }
}

async function start(item) {
  warning.value = ''
  edit.value = item ? { id: item.id, kind: item.kind, text: item.text } : { kind: 'goal', text: '' }
  top.value = 1
  await nextTick()
  top.value = 0
}

function cancel() {
  edit.value = null
  warning.value = ''
}

async function save() {
  try {
    const fields = { ...edit.value, text: memoryText(edit.value.kind, edit.value.text) }
    if (await memory.run('save', fields)) cancel()
  } catch (error) { warning.value = error.message }
}

async function confirmSuggestion(item) {
  const { kind, text, questionId } = item
  if (await memory.run('save', { kind, text, questionId })) memory.dismiss(item)
}

function remove(item) {
  if (memory.busy) return
  const before = data.value
  uni.showModal({
    title: item ? '删除这条记忆？' : '清空本课学习记忆？',
    content: item ? display(item) : '清空后无法恢复。原问答和练习记录仍会保留。',
    confirmText: item ? '删除' : '清空', confirmColor: '#ac382a',
    success({ confirm }) {
      if (!confirm || !alive || before !== data.value) return
      if (item) void memory.run('delete', { id: item.id })
      else void memory.run('clear')
    }
  })
}

function back() {
  if (!edit.value) return false
  cancel()
  return true
}
defineExpose({ back })
</script>

<style scoped>
.memory-box, .mem-section { display: flex; flex-direction: column; gap: 11px; }
.memory-box { padding: 9px 3px 20px; overflow-wrap: anywhere; }
.mem-row, .mem-kinds { display: flex; align-items: center; gap: 8px; }
.mem-row > :first-child { margin-right: auto; }
.mem-kinds { flex-wrap: wrap; }
.mem-heading, .mem-value { color: #24272c; font-size: 15px; line-height: 1.5; }
.mem-heading { font-weight: 650; }
.mem-info { color: #626973; font-size: 12px; line-height: 1.65; }
.mem-card { padding: 9px 11px 5px; border: 1px solid #e2e5ea; border-radius: 12px; background: #fff; }
.mem-value { padding: 6px 0; white-space: pre-wrap; }
.mem-label, .mem-flag { color: #424e5d; font-size: 12px; font-weight: 600; }
.mem-flag { color: #9d531b; }
.mem-flag.done { color: #146c51; }
.mem-link, .mem-pill {
  margin: 0; background: transparent; border: 0; padding: 6px 3px; font-size: 13px;
  line-height: 1.6; font-weight: 600; color: #303a46; min-height: 34px; flex: none;
}
.mem-link::after, .mem-pill::after { border: 0; }
.mem-link.danger { color: #a33727; }
.mem-pill { padding: 6px 11px; background: #ebeff4; border-radius: 9px; }
.mem-pill.chosen { color: white; background: #282623; }
.mem-text { box-sizing: border-box; width: 100%; height: 104px; padding: 10px; border-radius: 10px; border: 1px solid #d4d9df; font-size: 15px; line-height: 1.6; }
.mem-date { display: flex; align-items: center; }
</style>
