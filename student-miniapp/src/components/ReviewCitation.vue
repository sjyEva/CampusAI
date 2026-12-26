<template>
  <view v-if="item.source" class="review-citation">
    <view v-if="showQuote && item.quote && item.quote !== item.summary" class="excerpt">
      <template v-if="parts">{{ parts[0] }}<text class="quote-key">{{ highlight }}</text>{{ parts[1] }}</template>
      <template v-else>{{ item.quote }}</template>
    </view>
    <button class="source-link" @tap="$emit('open', item.source)">
      <view class="source-info">
        <view class="filename">{{ item.source.filename }}</view>
        <view class="location">{{ sourceLocation(item.source) }}</view>
      </view>
      <text class="action">看原文 ›</text>
    </button>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import { sourceLocation } from '../api/study.js'
const props = defineProps({
  item: { type: Object, required: true }, showQuote: { type: Boolean, default: true }, highlight: String
})
const parts = computed(() => {
  const split = props.highlight && props.item.quote?.split(props.highlight)
  return split?.length === 2 ? split : null
})
defineEmits(['open'])
</script>

<style scoped>
.review-citation { margin-top: 12px; padding: 0 11px; border-left: 3px solid var(--campus-gold); border-radius: 0 8px 8px 0; background: #f2f4f6; }
.excerpt { padding: 10px 0; color: #373f48; border-bottom: 1px solid #dadfe4; font-size: 14px; line-height: 1.7; white-space: pre-line; }
.quote-key { background: #f9e7ae; color: #39311a; font-weight: 650; }
.source-link { display: flex; align-items: center; justify-content: space-between; gap: 10px; min-height: 48px; padding: 8px 0; margin: 0; text-align: left; color: #20252b; line-height: 1.5; background: transparent; }
.source-link::after { border: none; }
.source-info { min-width: 0; white-space: normal; overflow-wrap: anywhere; }
.filename { font-size: 13px; font-weight: 650; }
.location { color: #535c67; font-size: 12px; }
.action { flex: none; font-size: 13px; font-weight: 650; }
</style>
