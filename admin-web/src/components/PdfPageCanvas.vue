<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'

const props = defineProps({
  document: { type: Object, required: true },
  number: { type: Number, required: true },
})
const emit = defineEmits(['ratio', 'failure'])
const canvas = ref(null)
let rendering
let stopped = false

onMounted(async () => {
  let page
  try {
    page = await props.document.getPage(props.number)
    if (stopped) return
    const base = page.getViewport({ scale: 1 })
    emit('ratio', base.width / base.height)
    const viewport = page.getViewport({ scale: Math.min(1800 / base.width, 3200 / base.height) })
    const target = canvas.value
    target.width = viewport.width
    target.height = viewport.height
    rendering = page.render({ canvasContext: target.getContext('2d'), viewport })
    await rendering.promise
  } catch (error) {
    if (!stopped) emit('failure', error)
  } finally {
    page?.cleanup()
  }
})

onBeforeUnmount(() => {
  stopped = true
  rendering?.cancel()
})
</script>

<template>
  <canvas ref="canvas" :aria-label="`第 ${number} 页`" />
</template>
