<script setup>
import { computed, ref } from 'vue'
import { materialDonut } from '../learning.js'

const props = defineProps({
  materials: { type: Array, default: () => [] },
  allMaterials: { type: Array, default: () => [] },
  materialVisits: { type: Number, default: 0 },
  callout: { type: String, default: '' },
  quiet: { type: String, default: '' },
})

const open = ref(false)

const canShowAll = computed(() => (props.allMaterials?.length || 0) > (props.materials?.length || 0))

function materialName(item) {
  const source = props.allMaterials.length ? props.allMaterials : props.materials
  const names = new Set(source.map((row) => row.courseName).filter(Boolean))
  return names.size > 1 && item.courseName ? `${item.courseName} · ${item.filename}` : item.filename
}
</script>

<template>
  <div v-if="materials.length" class="pad" :class="{ 'mix-body': materialVisits }">
    <div
      v-if="materialVisits"
      class="donut"
      :style="{ background: materialDonut(materials) }"
    >
      <span>{{ materials[0]?.share || 0 }}%</span>
    </div>
    <div>
      <p class="callout">{{ callout }}</p>
      <ul class="mix-legend">
        <li v-for="item in materials" :key="`${item.courseId}-${item.materialId}`">
          <i class="swatch" :style="{ background: item.tone }" />
          <span :title="materialName(item)">{{ materialName(item) }}</span>
          <span class="mix-meta">
            <b>{{ item.visitCount }} 次</b>
            <b>{{ item.favoriteCount }} 人收藏</b>
          </span>
        </li>
      </ul>
      <div class="mix-foot">
        <p class="quiet">{{ quiet }}</p>
        <button v-if="canShowAll" class="text-btn" type="button" @click="open = true">显示全部</button>
      </div>
    </div>
  </div>
  <div v-else class="pad">
    <p class="callout">{{ callout }}</p>
  </div>

  <el-dialog
    v-model="open"
    title="资料访问情况"
    width="640px"
    class="glass-dialog"
    align-center
  >
    <p class="dialog-note">按打开或下载次数排序，包含尚未被打开的资料。次数从开始采集起累计。</p>
    <ul class="mix-legend mix-legend-dialog">
      <li v-for="item in allMaterials" :key="`${item.courseId}-${item.materialId}`">
        <i class="swatch" :style="{ background: item.tone }" />
        <span :title="materialName(item)">{{ materialName(item) }}</span>
        <span class="mix-meta">
          <b>{{ item.visitCount }} 次</b>
          <b>{{ item.favoriteCount }} 人收藏</b>
        </span>
      </li>
    </ul>
    <template #footer>
      <el-button class="btn-ghost" @click="open = false">关闭</el-button>
    </template>
  </el-dialog>
</template>
