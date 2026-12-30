<template>
  <view class="drill">
    <view class="drill-heading">
      <text class="drill-label">{{ !entry.quiz ? '易混选项辨析' : typing ? '原文回忆' : '选项重练' }}</text>
      <text v-if="entry.quiz && !outcome?.correct" class="drill-meta">累计答错 {{ count }} 次</text>
    </view>
    <view class="drill-prompt">{{ round.prompt }}</view>
    <template v-if="!outcome">
      <template v-if="typing">
        <input class="study-field recall-input" aria-label="填入原文关键词" placeholder="凭记忆填入原文关键词"
          :value="typed" maxlength="100" confirm-type="done" :disabled="busy"
          @input="typed = $event.detail.value" @confirm="check()" />
        <view class="drill-links">
          <text v-if="hint" class="drill-meta" role="status">{{ round.hint }}</text>
          <button v-else class="drill-link" :disabled="busy" @tap="hint = true">给个提示</button>
          <button class="drill-link" :disabled="busy" @tap="useChoices = true">看选项</button>
        </view>
      </template>
      <template v-else-if="round.choices.length">
        <button v-for="(option, i) in round.choices" :key="i" class="drill-choice"
          :class="{ picked: picked === i }" :aria-pressed="picked === i" :disabled="busy"
          @tap="picked = i">{{ option }}</button>
      </template>
      <view v-else class="drill-meta">这道题的两个选项无法区分，可以直接查看解析。</view>
      <button v-if="typing || round.choices.length" class="study-btn is-primary" :disabled="!guess || busy"
        @tap="check()">{{ busy ? '核对中…' : '核对答案' }}</button>
      <button class="drill-link skip" :disabled="busy" @tap="check(true)">先看解析</button>
    </template>
    <template v-else>
      <view class="drill-report" role="status" :class="{ success: outcome.correct }">
        <view class="drill-verdict">{{ verdict }}</view>
        <view v-if="!outcome.skipped && !outcome.correct && outcome.guess !== entry.selected" class="answer">
          <text class="answer-label">本次答案</text><text>{{ outcome.guess }}</text>
        </view>
        <view class="answer"><text class="answer-label">上次错选</text><text>{{ entry.selected }}</text></view>
        <view class="answer right"><text class="answer-label">正确答案</text><text>{{ entry.correct }}</text></view>
      </view>
      <view v-if="entry.quiz && !outcome.correct" class="cause-panel">
        <view class="drill-heading">
          <text class="drill-label">我错在哪？</text>
          <text class="drill-meta">{{ cause ? '已存本机 · 再点取消' : '选填' }}</text>
        </view>
        <view class="causes">
          <button v-for="label in mistakeCauses" :key="label" class="cause"
            :class="{ picked: label === cause }" :aria-pressed="label === cause" :disabled="busy"
            @tap="$emit('cause', label === cause ? '' : label)">{{ label }}</button>
        </view>
        <view v-if="advice" class="advice" role="status">{{ advice }}</view>
      </view>
      <view class="drill-heading">
        <text class="drill-label">{{ entry.quiz ? '原文解析' : '辨析要点' }}</text>
        <text v-if="entry.status === 'generated'" class="drill-meta">AI 辅助解析</text>
      </view>
      <view class="analysis">{{ entry.analysis }}</view>
      <view v-if="entry.status === 'no_evidence'" class="drill-meta">未找到匹配课件，显示题库解析。</view>
      <view v-if="entry.suggestion" class="advice">{{ entry.suggestion }}</view>
      <ReviewCitation :item="entry" :highlight="round.canType ? entry.correct : ''" @open="$emit('open', $event)" />
    </template>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { mistakeCauses } from '../api/quiz-mistakes.js'
import { causeAdvice, contrastChoices, recallRound, sameRecallAnswer } from '../api/recall-round.js'
import ReviewCitation from './ReviewCitation.vue'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  entry: { type: Object, required: true }, outcome: Object, busy: Boolean, cause: String, count: Number
})
const emit = defineEmits(['check', 'cause', 'open'])
const typed = ref('')
const picked = ref(-1)
const useChoices = ref(false)
const hint = ref(false)
const round = computed(() => props.entry.quiz ? recallRound(props.entry.quiz) : {
  prompt: props.entry.prompt, term: props.entry.correct, choices: contrastChoices(props.entry), canType: false
})
const typing = computed(() => round.value.canType && !useChoices.value)
const guess = computed(() => typing.value ? typed.value.trim() : round.value.choices[picked.value])
const advice = computed(() => causeAdvice(props.cause, props.entry.selected, props.entry.correct))
const verdict = computed(() => {
  if (props.outcome.skipped) return '本次只看解析'
  if (props.outcome.correct) return props.entry.quiz ? '已订正，已移出自测错题' : '辨析正确'
  if (!props.entry.quiz) return '再比较两个选项的区别'
  if (props.outcome.guess === props.entry.selected) return '和上次答错的答案相同'
  return typing.value ? '与原文关键词不一致' : '再核对一下题目条件'
})

function check(skipped = false) {
  if (props.busy || props.outcome || (!skipped && !guess.value)) return
  const correct = !skipped && (typing.value
    ? sameRecallAnswer(guess.value, round.value.term) : guess.value === round.value.term)
  emit('check', { skipped, correct, guess: skipped ? '' : guess.value })
}
</script>

<style scoped>
.drill { padding: 15px; background: #fff; border: 1px solid #e2e0da; border-radius: 12px; color: #242422; overflow-wrap: anywhere; }
.drill-heading, .drill-links { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.drill-label, .drill-verdict { font-size: 14px; line-height: 1.5; font-weight: 650; }
.drill-meta { font-size: 12px; color: #63635f; line-height: 1.6; }
.drill-prompt { font-size: 17px; font-weight: 600; line-height: 1.75; margin: 12px 0; white-space: pre-line; }
.drill-link, .cause, .drill-choice { margin: 0; font-size: 14px; line-height: 1.5; background: transparent; color: #44433d; }
.drill-link::after, .cause::after, .drill-choice::after { border: none; }
.drill-link { padding: 8px 0; flex-shrink: 0; }
.drill .skip { margin: 4px auto -6px; color: #65645f; font-size: 13px; }
.drill .study-btn { width: 100%; margin: 10px 0 0; }
.drill .study-btn[disabled] { opacity: .48; }
.drill-choice, .cause { border: 1px solid #dbdbd6; border-radius: 8px; white-space: normal; }
.drill-choice { display: flex; align-items: center; padding: 11px; margin: 8px 0; text-align: left; }
.drill-choice::before { content: ''; width: 12px; height: 12px; flex: none; margin-right: 10px; border-radius: 50%; border: 1px solid #999892; }
.picked { background: #fbf5e3; border-color: #ab8a44; color: #403311; font-weight: 600; }
.drill-choice.picked::before { background: #84672c; border-color: #84672c; box-shadow: inset 0 0 0 3px #fff; }
.drill-report { background: #faf4e6; padding: 12px; border-radius: 8px; margin-bottom: 16px; }
.drill-report.success { background: #eef7f1; }
.answer { display: flex; gap: 12px; margin-top: 6px; font-size: 14px; line-height: 1.55; }
.answer-label { font-size: 13px; flex: none; color: #686258; }
.right { color: #125c45; font-weight: 650; }
.cause-panel { margin-bottom: 16px; }
.causes { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.cause { flex: 1 0 5em; padding: 8px 3px; font-size: 13px; }
.advice, .analysis { margin-top: 7px; font-size: 14px; line-height: 1.7; white-space: pre-line; }
.advice { padding: 9px 11px; border-radius: 8px; background: #f5f4ef; }
</style>
