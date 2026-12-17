<template>
  <view class="study-field password-row">
    <input class="password-input" :value="modelValue" :password="!visible" :placeholder="placeholder" :disabled="disabled"
      :aria-label="label" :maxlength="maxlength" @input="$emit('update:modelValue', $event.detail.value)"
      @confirm="$emit('confirm', $event.detail.value)" />
    <button class="study-text-btn password-toggle" :aria-label="(visible ? '隐藏' : '显示') + label"
      :disabled="disabled" :aria-pressed="visible" @tap="visible = !visible">
      <view aria-hidden="true" class="eye" :class="{ 'eye-closed': !visible }">
        <view v-if="visible" class="eye-pupil" />
        <view v-else class="eye-lashes" />
      </view>
    </button>
  </view>
</template>

<script setup>
import { ref } from 'vue'

defineProps({
  modelValue: { type: String, default: '' },
  placeholder: { type: String, default: '' },
  label: { type: String, default: '密码' },
  disabled: Boolean,
  maxlength: { type: Number, default: 140 }
})
defineEmits(['update:modelValue', 'confirm'])
const visible = ref(false)
</script>

<style scoped>
.password-row.study-field {
  display: flex; align-items: center; width: 100%; height: 84rpx;
  box-sizing: border-box; padding: 0 0 0 12px !important;
}
.password-row .password-input {
  flex: 1; width: 0; min-width: 0; height: 22px; margin: 0; padding: 0;
  border: 0; background: transparent; font: inherit;
}
.password-row .password-toggle {
  display: flex; align-items: center; justify-content: center;
  flex: 0 0 44px; width: 44px; height: 100%; min-height: 0; margin: 0; padding: 0;
  color: var(--campus-ink, #393632);
}
.eye {
  position: relative; display: flex; align-items: center; justify-content: center;
  width: 19px; height: 12px; box-sizing: border-box;
  border: 1.5px solid currentColor; border-radius: 65% 65%;
}
.eye-pupil { width: 5px; height: 5px; border-radius: 50%; background: currentColor; }
.eye-closed { height: 8px; margin-top: -4px; border-width: 0 0 1.5px; border-radius: 0 0 60% 60%; }
.eye-lashes, .eye-lashes::before, .eye-lashes::after { width: 1.5px; height: 4px; background: currentColor; }
.eye-lashes { position: absolute; bottom: -4px; left: 9px; }
.eye-lashes::before, .eye-lashes::after { content: ''; position: absolute; top: -1px; }
.eye-lashes::before { left: -6px; transform: rotate(28deg); }
.eye-lashes::after { right: -6px; transform: rotate(-28deg); }
</style>
