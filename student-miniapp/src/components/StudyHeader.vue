<template>
  <view class="study-nav" :class="{ 'reader-nav': reader }" :style="{ paddingTop: metrics.status + 'px', '--study-nav-row': metrics.rowHeight + 'px' }">
    <view class="nav" :style="{ minHeight: metrics.rowHeight + 'px' }">
      <view class="leading">
        <button v-if="back" class="study-text-btn study-back back" aria-label="返回" @tap="goBack">
          <view class="study-back-icon" />
        </button>
        <button v-if="showProfile" class="avatar" aria-label="打开个人中心" @tap="$emit('profile')">
          <view class="avatar-face">
            <image v-if="profile?.avatar" class="avatar-image" :src="profile.avatar" mode="aspectFill" />
            <text v-else>{{ initial }}</text>
          </view>
        </button>
      </view>
      <view class="nav-title">
        <text class="name">{{ title }}</text>
        <text v-if="!reader" class="mode">{{ mode === 'live' ? '已连接后端' : '演示数据' }}</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { backToPrevious, navigationMetrics } from '../utils/study-ui.js'

const props = defineProps({
  title: { type: String, required: true },
  mode: { type: String, default: 'demo' },
  profile: { type: Object, default: () => ({ nickname: '同学', avatar: '' }) },
  showProfile: { type: Boolean, default: true },
  back: Boolean,
  reader: Boolean,
  beforeBack: Function,
  fallback: String
})
defineEmits(['profile'])
const metrics = ref(navigationMetrics())
const initial = computed(() => Array.from(props.profile?.nickname || '同学')[0])

function refreshMetrics() { metrics.value = navigationMetrics() }
onMounted(() => uni.onWindowResize?.(refreshMetrics))
onUnmounted(() => uni.offWindowResize?.(refreshMetrics))

function goBack() {
  if (!props.beforeBack?.()) backToPrevious(props.fallback)
}
</script>

<style scoped>
.study-nav .back { overflow: visible; }
</style>
