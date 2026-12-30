<template>
  <view class="study-stack practice-review">
    <view v-if="!questionId" class="learning-card study-stack">
      <view class="study-heading">{{ attempt.score }} 分</view>
      <view class="study-small">答对 {{ attempt.correct }} / {{ attempt.total }} 题 · {{ attempt.chapterTitle }}</view>
    </view>
    <view v-for="item in items" :key="item.id" class="learning-card study-stack">
      <view class="study-subtitle">{{ item.prompt }}</view>
      <view class="study-small" :class="item.isCorrect ? 'learning-correct' : 'learning-incorrect'">
        {{ item.isCorrect ? '答对' : '答错' }} · 你的答案 {{ item.options[item.selected] }}
      </view>
      <view v-if="!item.isCorrect" class="study-small">正确答案 {{ item.options[item.correct] }}</view>
      <view class="study-text">{{ item.explanation }}</view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ attempt: { type: Object, required: true }, questionId: String })
const items = computed(() => props.questionId ? props.attempt.items.filter(item => item.id === props.questionId) : props.attempt.items)
</script>
