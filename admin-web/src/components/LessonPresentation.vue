<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { lessonSlides } from '../lessonSlides.js'
import css from './lessonProjection.css?raw'

const props = defineProps({ lesson: { type: Object, required: true } })
const emit = defineEmits(['close'])
const content = lessonSlides(props.lesson, css, true)
const dialog = ref(null)
const frame = ref(null)
let trigger

function onClose(event) {
  if (event.source === frame.value?.contentWindow && event.data === 'campusai:close-lesson') emit('close')
}

onMounted(() => {
  trigger = document.activeElement
  window.addEventListener('message', onClose)
  dialog.value.showModal()
  frame.value.focus()
})
onBeforeUnmount(() => {
  window.removeEventListener('message', onClose)
  dialog.value.close()
  if (trigger?.isConnected) trigger.focus({ preventScroll: true })
})
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" aria-label="课堂演示" @cancel.prevent="emit('close')">
      <iframe ref="frame" title="课堂演示课件" sandbox="allow-scripts" :srcdoc="content" />
    </dialog>
  </Teleport>
</template>

<style scoped>
dialog, iframe { width: 100%; height: 100%; max-width: none; max-height: none; border: none; padding: 0; margin: 0; overflow: hidden; }
dialog { position: fixed; inset: 0; }
dialog::backdrop, dialog { background: #faf8f2; }
iframe { display: block; }
</style>
