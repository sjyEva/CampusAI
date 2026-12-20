<template>
  <view class="spreadsheet-preview study-stack">
    <view v-for="table in preview.tables" :key="table.key" class="spreadsheet-sheet">
      <view class="study-caption sheet-name">工作表 {{ table.name }}</view>
      <scroll-view scroll-x class="sheet-scroller">
        <view class="sheet-table" :style="{ width: 34 + table.columns.length * 108 + 'px' }">
          <view class="sheet-row sheet-header">
            <view class="sheet-number">行</view>
            <view v-for="column in table.columns" :key="column" class="sheet-cell">{{ column }}</view>
          </view>
          <view v-for="row in table.rows" :key="row.number" class="sheet-row">
            <view class="sheet-number">{{ row.number }}</view>
            <view v-for="(value, index) in row.values" :key="table.columns[index]" class="sheet-cell">
              <text selectable>{{ value }}</text>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>
    <view v-for="source in preview.unparsed" :key="source.chunkId" class="preview-text">
      <view class="study-caption">{{ sourceLocation(source) }}</view>
      <view class="study-text">{{ source.text }}</view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import { spreadsheetPreview } from '../utils/spreadsheet-preview.js'
import { sourceLocation } from '../api/study.js'

const props = defineProps({ sources: { type: Array, required: true } })
const preview = computed(() => spreadsheetPreview(props.sources))
</script>

<style scoped>
.spreadsheet-sheet, .sheet-scroller { width: 100%; min-width: 0; }
.sheet-name { padding: 3px 0 7px; font-weight: 600; }
.sheet-scroller { display: block; box-sizing: border-box; border: 1px solid var(--campus-line-strong); background: var(--campus-surface); }
.sheet-table { color: var(--campus-ink); }
.sheet-row { display: flex; align-items: stretch; }
.sheet-cell, .sheet-number { box-sizing: border-box; flex: none; border-right: 1px solid var(--campus-line); border-bottom: 1px solid var(--campus-line); padding: 8px; font-size: 13px; line-height: 1.55; }
.sheet-cell { width: 108px; min-height: 36px; white-space: pre-wrap; word-break: break-all; overflow-wrap: anywhere; }
.sheet-number { width: 34px; text-align: center; color: var(--campus-muted); background: #f1f2f4; padding: 8px 3px; }
.sheet-header .sheet-cell { background: #edeff2; color: var(--campus-muted); text-align: center; font-weight: 600; }
</style>
