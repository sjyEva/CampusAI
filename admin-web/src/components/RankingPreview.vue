<script setup>
import { ref } from 'vue'

defineProps({
  items: { type: Array, required: true },
  title: { type: String, required: true },
})
const limit = 5
const open = ref(false)
</script>

<template>
  <slot :items="items.slice(0, limit)" />
  <template v-if="items.length > limit">
    <button type="button" class="text-btn" style="align-self: flex-start" @click="open = true">显示全部</button>
    <el-dialog v-model="open" :title="title" width="min(640px, 92vw)" class="glass-dialog" append-to-body align-center destroy-on-close>
      <div class="ranking-list">
        <slot :items="items" />
      </div>
    </el-dialog>
  </template>
</template>

<style scoped>
.ranking-list {
  max-height: 60vh;
  overflow: auto;
}
.ranking-list :deep(.hot-share li span),
.ranking-list :deep(.bar-name) {
  white-space: normal;
  overflow-wrap: anywhere;
}
</style>
