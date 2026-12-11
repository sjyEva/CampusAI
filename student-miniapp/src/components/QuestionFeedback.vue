<template>
  <view class="study-actions question-feedback">
    <text class="study-caption">{{ demo ? '回答反馈 · 仅本机' : '回答反馈' }}</text>
    <button v-for="option in options" :key="option.id" class="study-text-btn"
      :class="{ 'feedback-selected': value === option.id }" :aria-pressed="value === option.id" :disabled="pending"
      @tap="$emit('change', option.id)">{{ option.name }}</button>
  </view>
</template>

<script setup>
defineProps({ value: String, demo: Boolean, pending: Boolean })
defineEmits(['change'])
const options = [{ id: 'helpful', name: '有用' }, { id: 'unhelpful', name: '无用' }]
</script>
