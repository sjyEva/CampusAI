<template>
  <view v-if="item.source" class="review-citation">
    <view v-if="item.quote && item.quote !== item.summary" class="study-small">「{{ item.quote }}」</view>
    <button class="study-text-btn review-link" @tap="$emit('open', item.source)">
      {{ item.source.filename }} · {{ sourceLocation(item.source) }} ›
    </button>
  </view>
</template>

<script setup>
import { sourceLocation } from '../api/study.js'
defineProps({ item: { type: Object, required: true } })
defineEmits(['open'])
</script>

<style scoped>
.review-citation { margin-top: 8px; padding-left: 10px; border-left: 2px solid var(--campus-gold); }
.review-link { display: block; margin: 0; padding: 4px 0; min-height: 36px; white-space: normal; text-align: left; line-height: 1.5; overflow-wrap: anywhere; }
</style>
