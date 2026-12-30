<template>
  <StudySelect class="study-course-filter" label="课程" :options="options" label-key="name" :value="index" @change="select" />
</template>

<script setup>
import { computed } from 'vue'
import StudySelect from './StudySelect.vue'

const props = defineProps({ options: { type: Array, required: true }, modelValue: { type: String, default: null } })
const emit = defineEmits(['update:modelValue'])
const index = computed(() => Math.max(0, props.options.findIndex(course => course.id === props.modelValue)))

function select(event) {
  const course = event.option
  if (course) emit('update:modelValue', course.id)
}
</script>
