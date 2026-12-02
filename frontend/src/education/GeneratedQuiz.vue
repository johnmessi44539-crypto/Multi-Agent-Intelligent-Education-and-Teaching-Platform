<template>
  <div class="page-heading">
    <h1>RAG 练习生成</h1>
    <p>先检索相关学习资料，再用命中的原文出题。提交后可以逐题查看解析和出处。</p>
  </div>

  <div class="generated-setup">
    <form class="surface generated-form" @submit.prevent="generateQuiz">
      <h2>生成新练习</h2>
      <label for="generation-topic">出题主题 <span class="muted-copy">选填</span></label>
      <input id="generation-topic" v-model="query" :maxlength="maxQueryLength"
        :placeholder="mistakeMode ? '例如：整数除法，留空由学习诊断选择' : '例如：信息来源核验，留空则按资料出题'" :disabled="generating" />
      <div class="generated-fields">
        <div v-if="mistakeMode">
          <label for="generation-period">错题范围</label>
          <select id="generation-period" v-model="reviewPeriod" :disabled="generating">
            <option value="recent">近 30 天</option>
            <option value="last_week">上周</option>
          </select>
        </div>
        <div v-else>
          <label for="generation-material">资料范围</label>
          <select id="generation-material" v-model="materialId" :disabled="generating || materialsLoading || Boolean(materialsError) || !materials.length">
            <option value="">全部已导入资料</option>
            <option v-for="item in materials" :key="item.id" :value="item.id">{{ item.title }}</option>
          </select>
        </div>
        <div>
          <label for="generation-count">题目数量</label>
          <select id="generation-count" v-model.number="count" :disabled="generating">
            <option v-for="number in (mistakeMode ? 3 : 8)" :key="number" :value="number">{{ number }} 题</option>
          </select>
        </div>
      </div>
      <div class="generation-mode">
        <label for="generation-mode">出题方式</label>
        <select id="generation-mode" v-model="generationMode" :disabled="generating" aria-describedby="generation-mode-help">
          <option value="rules">规则出题</option>
          <option value="reviewed" :disabled="!reviewedConfigured">双 Agent 审题</option>
          <option value="mistakes" :disabled="!reviewedConfigured">错题复习</option>
        </select>
        <p id="generation-mode-help" class="muted-copy">
          {{ modeHelp }}
        </p>
      </div>
      <template v-if="!mistakeMode">
        <p v-if="materialsLoading" class="muted-copy" role="status">正在载入学习资料…</p>
        <div v-else-if="materialsError" class="generated-form-note"><p class="status-error" role="alert">{{ materialsError }}</p><button class="text-link" type="button" @click="$emit('reload-materials')">重新载入资料</button></div>
        <div v-else-if="!materials.length" class="generated-form-note"><p class="muted-copy">先导入资料，再围绕其中的知识点出题。</p><button class="text-link" type="button" @click="$emit('open-materials')">前往学习资料 <span aria-hidden="true">→</span></button></div>
      </template>
      <p v-if="generationError" class="status-error" role="alert">{{ generationError }}</p>
      <div class="generated-form-actions">
        <button class="primary-button" type="submit" :disabled="!canGenerate">{{ generating ? '正在出题…' : generationError ? '重试出题' : '生成练习' }} <span v-if="!generating" aria-hidden="true">→</span></button>
        <p v-if="generating" class="muted-copy" role="status">{{ generationStatus[generationMode] }}</p>
      </div>
    </form>

    <section class="surface generated-history" aria-labelledby="generated-history-title">
      <div class="section-heading"><h2 id="generated-history-title">已生成的练习</h2><button class="text-link" type="button" :disabled="historyLoading || isBusy" @click="loadQuizList">刷新</button></div>
      <p v-if="historyLoading && !quizHistory.length" class="muted-copy" role="status">正在载入练习…</p>
      <p v-else-if="historyError" class="status-error" role="alert">{{ historyError }}</p>
      <p v-else-if="!quizHistory.length" class="muted-copy">生成后，练习和答题记录会保存在这里。</p>
      <p v-if="openError" class="status-error" role="alert">{{ openError }}</p>
      <ul v-if="quizHistory.length" class="generated-history-list">
        <li v-for="item in quizHistory" :key="item.id">
          <button type="button" :disabled="isBusy" :aria-current="quiz?.id === item.id ? 'true' : undefined" @click="openQuiz(item.id)">
            <span><strong>{{ item.query || '资料综合练习' }}</strong><time :datetime="item.created_at">{{ formatDate(item.created_at) }}{{ modeLabels[item.mode] ? ' · ' + modeLabels[item.mode] : '' }}</time></span>
            <span>{{ item.question_count }} 题 · {{ item.attempt_count }} 次作答 <span aria-hidden="true">→</span></span>
          </button>
        </li>
      </ul>
    </section>
  </div>

  <section v-if="quiz" class="surface generated-session" aria-labelledby="generated-session-title">
    <div class="section-heading generated-session-heading">
      <div>
        <h2 id="generated-session-title" ref="sessionHeading" tabindex="-1">{{ quiz.query || '资料综合练习' }}</h2>
        <p v-if="modeLabels[quiz.mode]" class="muted-copy">{{ modeLabels[quiz.mode] }} · {{ quiz.model_calls.length }} 次模型调用</p>
      </div>
      <span class="muted-copy">{{ answeredCount }}/{{ quiz.questions.length }} 已作答</span>
    </div>
    <div v-if="quiz.review_focus" class="generated-focus">
      <div>
        <strong>复习重点 · {{ quiz.review_focus.topic }}</strong>
        <p>依据《{{ quiz.review_focus.lesson_title }}》{{ formatDate(quiz.review_focus.submitted_at) }} 的错题 · 本时段答错 {{ quiz.review_focus.times_missed }} 次</p>
      </div>
      <button type="button" class="text-link" :disabled="isBusy" @click="$emit('open-review-evidence', quiz.review_focus.attempt_id)">查看原作答</button>
    </div>
    <details v-if="quiz.steps?.length" class="generated-steps">
      <summary>查看出题过程</summary>
      <ol><li v-for="(step, index) in quiz.steps" :key="index"><strong>{{ stepLabels[step.name] || step.name }}</strong><p>{{ step.detail }}</p></li></ol>
      <div v-if="quiz.model_calls?.length" class="generated-model-usage">
        <h3>模型用量</h3>
        <p v-if="usageTotals" class="muted-copy">合计输入 {{ usageTotals.input }} · 输出 {{ usageTotals.output }} Token</p>
        <ul>
          <li v-for="(call, index) in quiz.model_calls" :key="index">
            <strong>{{ stepLabels[call.stage] || call.stage }}</strong>
            <p>{{ call.model }} · {{ call.latency_ms }} 毫秒</p>
            <p v-if="call.input_tokens != null || call.output_tokens != null">输入 {{ call.input_tokens ?? '未返回' }} · 输出 {{ call.output_tokens ?? '未返回' }} Token</p>
            <p v-else>模型服务未返回 Token 统计。</p>
          </li>
        </ul>
      </div>
    </details>
    <div v-if="attemptsError" class="generated-form-note"><p class="status-error" role="alert">{{ attemptsError }}</p><button class="text-link" type="button" :disabled="isBusy" @click="openQuiz(quiz.id)">重新载入答题记录</button></div>
    <form @submit.prevent="submitQuiz">
      <div v-if="result" class="practice-result generated-score" role="status"><strong>得分 {{ result.correct }} / {{ result.total }}</strong><span>答题记录已保存</span></div>
      <fieldset v-for="(question, index) in quiz.questions" :key="question.id" class="practice-question" :disabled="isBusy || Boolean(result)">
        <legend><span>{{ index + 1 }}.</span> {{ question.prompt }}</legend>
        <label v-for="option in question.options" :key="option.id" :class="{ checked: answers[question.id] === option.id }">
          <input v-model="answers[question.id]" type="radio" :name="question.id" :value="option.id" />{{ option.text }}
        </label>
        <div v-if="feedback[question.id]" :class="['question-feedback', { incorrect: !feedback[question.id].correct }]">
          <strong>{{ feedback[question.id].correct ? '回答正确' : `正确答案为「${feedback[question.id].correct_option_text}」` }}</strong>
          <p>{{ feedback[question.id].explanation }}</p>
          <details v-if="feedback[question.id].source" class="generated-citation">
            <summary>原文依据 · {{ feedback[question.id].source.title }}</summary>
            <blockquote>{{ feedback[question.id].source.excerpt }}</blockquote>
          </details>
        </div>
      </fieldset>
      <p v-if="submitError" class="status-error" role="alert">{{ submitError }}</p>
      <div class="practice-actions">
        <button v-if="result" class="secondary-button" type="button" :disabled="isBusy" @click="resetQuiz">再做一次</button>
        <button v-else class="primary-button" type="submit" :disabled="isBusy || !quiz.questions.length || answeredCount !== quiz.questions.length">{{ submitting ? '提交中…' : '提交答案' }}</button>
      </div>
    </form>
    <section v-if="attempts.length" class="generated-attempts" aria-labelledby="generated-attempts-title">
      <h3 id="generated-attempts-title">答题记录</h3>
      <ul>
        <li v-for="attempt in attempts" :key="attempt.id">
          <time :datetime="attempt.submitted_at">{{ formatDate(attempt.submitted_at) }}</time><strong>{{ attempt.correct }} / {{ attempt.total }}</strong>
          <button class="text-link" type="button" :disabled="isBusy || result?.id === attempt.id" @click="reviewAttempt(attempt, true)">{{ result?.id === attempt.id ? '正在查看' : '查看解析' }}</button>
        </li>
      </ul>
    </section>
  </section>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { education } from './api'
import { formatDate } from './dates'

const props = defineProps({
  materials: { type: Array, required: true },
  materialsLoading: Boolean,
  materialsError: { type: String, default: '' },
  draft: { type: Object, default: null }
})
defineEmits(['open-materials', 'reload-materials', 'open-review-evidence'])

const maxQueryLength = 300
const stepLabels = {
  diagnose: '学习诊断 Agent', retrieve: 'RAG 检索（BM25）', compose: '规则组题', author: '出题 Agent',
  review: '独立审题', revise: '定向返工', validate: '原文校验'
}
const modeLabels = { reviewed: '双 Agent 审题', mistakes: '错题复习' }
const generationStatus = {
  rules: '正在检索资料并核验题目。',
  reviewed: '正在检索、出题并审查，可能需要约一分钟。',
  mistakes: '正在诊断错题、生成并审查新题。'
}
const query = ref(props.draft?.topic ?? '')
const materialId = ref('')
const generationMode = ref(props.draft?.mode ?? 'rules')
const mistakeMode = computed(() => generationMode.value === 'mistakes')
const count = ref(mistakeMode.value ? Math.min(props.draft?.count ?? 2, 3) : props.draft?.count ?? 3)
const reviewPeriod = ref(props.draft?.review_period ?? 'recent')
const reviewedConfigured = ref(false)
const quiz = ref(null)
const quizHistory = ref([])
const attempts = ref([])
const answers = ref({})
const result = ref(null)
const sessionHeading = ref(null)
const generating = ref(false)
const opening = ref(false)
const submitting = ref(false)
const historyLoading = ref(false)
const generationError = ref('')
const historyError = ref('')
const openError = ref('')
const attemptsError = ref('')
const submitError = ref('')
let listRequest = 0

const isBusy = computed(() => generating.value || opening.value || submitting.value)
const canGenerate = computed(() => !isBusy.value
  && (generationMode.value === 'rules' || reviewedConfigured.value)
  && (mistakeMode.value || (!props.materialsLoading && !props.materialsError && props.materials.length > 0)))
const modeHelp = computed(() => {
  if (!reviewedConfigured.value) return '配置学习模型后，可以使用双 Agent 审题和错题复习。'
  if (mistakeMode.value) return '从所选时段的错题中选出复习重点，再检索对应的课内资料。'
  if (generationMode.value === 'reviewed') return '独立审查题目，有问题时仅修改被退回的题。'
  return '从所选资料中提取可核对的题目。'
})
const answeredCount = computed(() => quiz.value?.questions.filter((item) => answers.value[item.id]).length || 0)
const feedback = computed(() => Object.fromEntries((result.value?.items || []).map((item) => [item.question_id, item])))
const usageTotals = computed(() => {
  const calls = quiz.value?.model_calls
  if (!calls?.length || calls.some((call) => call.input_tokens == null || call.output_tokens == null)) return null
  return calls.reduce((total, call) => ({
    input: total.input + call.input_tokens,
    output: total.output + call.output_tokens
  }), { input: 0, output: 0 })
})

onMounted(() => {
  loadQuizList()
  loadCapabilities()
})

watch([query, materialId, count, generationMode, reviewPeriod], () => { generationError.value = '' })
watch(mistakeMode, (selected) => {
  if (selected && count.value > 3) count.value = 3
})
watch(() => props.materials, (items) => {
  if (!items.some((item) => item.id === materialId.value)) materialId.value = ''
})

async function loadQuizList() {
  const request = ++listRequest
  historyLoading.value = true
  historyError.value = ''
  try {
    const items = await education.generatedQuizzes()
    if (request === listRequest) quizHistory.value = items
  } catch (error) {
    if (request === listRequest) historyError.value = error.message
  } finally {
    if (request === listRequest) historyLoading.value = false
  }
}

async function loadCapabilities() {
  try {
    const capabilities = await education.quizCapabilities()
    reviewedConfigured.value = capabilities.reviewed_configured === true
  } catch {
    reviewedConfigured.value = false
  }
}

async function generateQuiz() {
  if (!canGenerate.value) return
  generating.value = true
  generationError.value = ''
  openError.value = ''
  try {
    const generated = await education.generateQuiz({
      query: query.value.trim(), count: count.value, mode: generationMode.value,
      material_id: mistakeMode.value ? undefined : materialId.value || undefined,
      review_period: mistakeMode.value ? reviewPeriod.value : undefined
    })
    showQuiz(generated, [])
    await loadQuizList()
  } catch (error) {
    generationError.value = error.message
  } finally {
    generating.value = false
  }
}

async function openQuiz(id) {
  if (isBusy.value) return
  opening.value = true
  openError.value = ''
  try {
    const [details, records] = await Promise.allSettled([education.generatedQuiz(id), education.generatedQuizAttempts(id)])
    if (details.status === 'rejected') throw details.reason
    showQuiz(details.value, records.status === 'fulfilled' ? records.value : [])
    if (records.status === 'rejected') attemptsError.value = records.reason.message
  } catch (error) {
    openError.value = error.message
  } finally {
    opening.value = false
  }
}

function showQuiz(details, records) {
  quiz.value = details
  attempts.value = records
  attemptsError.value = ''
  resetQuiz()
  if (records.length) reviewAttempt(records[0])
  focusSession()
}

function resetQuiz() {
  result.value = null
  answers.value = {}
  submitError.value = ''
}

function reviewAttempt(attempt, focus = false) {
  answers.value = Object.fromEntries(attempt.items.map((item) => [item.question_id, item.selected_option_id]))
  result.value = attempt
  submitError.value = ''
  if (focus) focusSession()
}

async function focusSession() {
  await nextTick()
  sessionHeading.value?.focus()
}

async function submitQuiz() {
  if (isBusy.value || result.value || !quiz.value?.questions.length || answeredCount.value !== quiz.value.questions.length) return
  submitting.value = true
  submitError.value = ''
  try {
    const scored = await education.gradeGeneratedQuiz(quiz.value.id, answers.value)
    attempts.value = [scored, ...attempts.value]
    reviewAttempt(scored, true)
    await loadQuizList()
  } catch (error) {
    submitError.value = error.message
  } finally {
    submitting.value = false
  }
}
</script>
