<template>
  <picker class="study-course-filter" :range="options" range-key="name" :value="index" @change="select">
    <view class="study-field study-picker" aria-label="按课程筛选">
      <text>课程</text><text class="course-filter-name">{{ options[index].name }} ›</text>
    </view>
  </picker>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ options: { type: Array, required: true }, modelValue: { type: String, default: null } })
const emit = defineEmits(['update:modelValue'])
const index = computed(() => Math.max(0, props.options.findIndex(course => course.id === props.modelValue)))

function select(event) {
  const course = props.options[Number(event.detail.value)]
  if (course) emit('update:modelValue', course.id)
}
</script>
