<template>
  <div class="learning-shell">
    <a class="skip-link" href="#learning-content" @click.prevent="$refs.learningContent.focus()">跳至主要内容</a>
    <aside class="learning-sidebar">
      <a class="learning-brand" href="#home" @click="navigate('home')">
        <span class="brand-emblem" aria-hidden="true"><i></i><i></i></span>
        <span><strong>EchoMind</strong><small>学习工作台</small></span>
      </a>

      <nav class="learning-nav" aria-label="学习工作台">
        <a v-for="item in navigation" :key="item.id" :href="`#${item.id}`"
          :class="{ selected: page === item.id }" :aria-current="page === item.id ? 'page' : undefined"
          @click="navigate(item.id)">
          <span class="nav-symbol" aria-hidden="true">{{ item.symbol }}</span>{{ item.label }}
        </a>
      </nav>

    </aside>

    <div class="learning-body">
      <header class="learning-topbar">
        <span>学习工作台 <span class="breadcrumb-divider" aria-hidden="true">/</span> <strong>{{ pageLabel }}</strong></span>
        <span :class="['service-status', { unavailable: courseError }]" role="status">
          <span></span>{{ courseLoading ? '连接中' : courseError ? '服务不可用' : '服务已连接' }}
        </span>
      </header>

      <main id="learning-content" ref="learningContent" class="learning-main" tabindex="-1">
        <template v-if="page === 'home'">
          <section class="learning-hero" aria-labelledby="home-title">
            <div class="hero-copy">
              <h1 id="home-title">今天想学点什么？</h1>
              <p>阅读课程、向导师提问，再用练习和闪卡检验掌握程度。</p>
              <button v-if="selectedLessonId" class="primary-button" type="button" @click="navigate('courses')">阅读课节 <span aria-hidden="true">→</span></button>
            </div>
            <div class="hero-notebook" aria-hidden="true">
              <div class="notebook-sheet"><span></span><i></i><i></i><i></i><b>✦</b></div>
            </div>
          </section>

          <section class="home-courses" aria-labelledby="home-courses-title">
            <div class="section-heading">
              <div><h2 id="home-courses-title">课程目录</h2><p>选择一门课开始阅读。</p></div>
              <a href="#courses" class="text-link" @click="navigate('courses')">全部课程 <span aria-hidden="true">→</span></a>
            </div>
            <p v-if="courseLoading" class="empty-panel" role="status">正在载入课程…</p>
            <div v-else-if="courseError" class="empty-panel"><p role="alert">{{ courseError }}</p><button class="secondary-button" type="button" @click="loadCourses">重试</button></div>
            <p v-else-if="!courses.length" class="empty-panel">目前没有可用课程。</p>
            <div v-else class="course-cards">
              <article v-for="(course, index) in courses" :key="course.id" :class="['course-card', `course-tone-${index % 3}`]">
                <div class="course-card-top"><span class="course-icon" aria-hidden="true">{{ courseSymbols[index % courseSymbols.length] }}</span><span>{{ course.category }}</span></div>
                <h3>{{ course.title }}</h3>
                <p>{{ course.description }}</p>
                <div class="course-card-footer">
                  <span>{{ course.lessons.length }} 节课<span v-if="completedIn(course)"> · 已完成 {{ completedIn(course) }}</span></span>
                  <button type="button" class="text-link" :disabled="!course.lessons.length" @click="openCourse(course)" :aria-label="`学习${course.title}`">进入课程 <span aria-hidden="true">→</span></button>
                </div>
              </article>
            </div>
          </section>

          <section class="overview-progress" aria-labelledby="overview-title">
            <div><h2 id="overview-title">学习进度</h2><p>每提交一次完整练习，对应课节就会标为已练习。</p></div>
            <div v-if="!progressError && !progressLoading" class="overview-count"><strong>{{ completedIds.size }}<small> / {{ lessonCount }}</small></strong><span>已练习课节</span></div>
            <p v-else-if="progressError" class="status-error" role="alert">{{ progressError }}</p>
            <p v-else role="status">正在载入进度…</p>
            <a href="#progress" class="text-link" @click="navigate('progress')">查看进度 <span aria-hidden="true">→</span></a>
          </section>
        </template>

        <template v-else-if="page === 'courses'">
          <div class="page-heading"><h1>课程学习</h1><p>阅读课节，做一次练习巩固知识点。</p></div>
          <p v-if="courseLoading" class="empty-panel" role="status">正在载入课程…</p>
          <div v-else-if="courseError" class="empty-panel"><p role="alert">{{ courseError }}</p><button class="secondary-button" type="button" @click="loadCourses">重试</button></div>
          <p v-else-if="!courses.length" class="empty-panel">目前没有可用课程。</p>
          <div v-else class="lesson-layout">
            <nav class="lesson-outline surface" aria-label="课程目录">
              <div v-for="course in courses" :key="course.id" class="course-outline-group">
                <h2>{{ course.title }}</h2>
                <button v-for="item in course.lessons" :key="item.id" type="button" :class="{ active: selectedLessonId === item.id }"
                  :aria-current="selectedLessonId === item.id ? 'true' : undefined" @click="chooseLesson(item.id)">
                  <span aria-hidden="true">{{ completedIds.has(item.id) ? '✓' : '○' }}</span>{{ item.title }}
                </button>
              </div>
            </nav>
            <article class="lesson-reader surface" aria-labelledby="reader-title">
              <p v-if="lessonLoading" role="status">正在载入课节…</p>
              <div v-else-if="lessonError"><p class="status-error" role="alert">{{ lessonError }}</p><button class="secondary-button" type="button" @click="loadLesson(selectedLessonId)">重试</button></div>
              <template v-else-if="lesson">
                <p class="eyebrow">{{ selectedCourse?.title }}</p>
                <h2 id="reader-title">{{ lesson.title }}</h2>
                <p class="lesson-summary">{{ lesson.summary }}</p>
                <div class="lesson-content">{{ lesson.content }}</div>
                <div class="reader-actions">
                  <button type="button" class="primary-button" @click="navigate('practice')">开始练习 <span aria-hidden="true">→</span></button>
                  <button type="button" class="secondary-button" @click="navigate('tutor')">向导师提问</button>
                </div>
              </template>
              <p v-else>请选择一节课。</p>
            </article>
          </div>
        </template>

        <template v-else-if="page === 'tutor'">
          <div class="page-heading"><h1>学习导师</h1><p>围绕当前课节提问，参考课程和已添加的学习资料。</p></div>
          <section class="surface tutor-surface">
            <div class="tutor-controls">
              <label class="lesson-select">当前课节
                <select :value="selectedLessonId" :disabled="!lessonChoices.length || tutorBusy" @change="chooseLesson($event.target.value)">
                  <option v-if="!lessonChoices.length" value="">暂无可选课节</option>
                  <optgroup v-for="course in courses" :key="course.id" :label="course.title">
                    <option v-for="item in course.lessons" :key="item.id" :value="item.id">{{ item.title }}</option>
                  </optgroup>
                </select>
              </label>
              <fieldset class="tutor-modes" @change="tutorError = ''">
                <legend>回答方式</legend>
                <label v-for="item in tutorModes" :key="item.id" :class="{ active: tutorMode === item.id }">
                  <input v-model="tutorMode" type="radio" name="mode" :value="item.id" :disabled="tutorBusy" />{{ item.label }}
                </label>
              </fieldset>
            </div>
            <p v-if="courseError" class="status-error" role="alert">{{ courseError }}</p>
            <div ref="chatLog" class="tutor-log" role="log" aria-label="导师对话">
              <div v-if="!tutorMessages.length" class="tutor-empty"><strong>{{ modeDetails.label }}</strong><p>{{ modeDetails.description }}</p><button class="secondary-button" type="button" :disabled="!selectedLessonId || tutorBusy" @click="tutorDraft = modeDetails.sample">{{ modeDetails.sample }}</button></div>
              <article v-for="(message, index) in tutorMessages" :key="index" :class="['tutor-message', message.role]">
                <div class="message-label">
                  {{ message.role === 'user' ? '我' : '学习导师' }}
                  <span v-if="message.source === 'demo'" class="source-label">本地演示</span>
                  <span v-else-if="message.source === 'model'" class="source-label">模型回答</span>
                  <span v-if="message.route?.intent && routeSources[message.route.source]" class="source-label">
                    {{ taskLabels[message.route.intent] }} · {{ routeSources[message.route.source] }}
                  </span>
                </div>
                <p>{{ message.content }}</p>
                <div v-if="index === tutorMessages.length - 1 && message.route?.choices?.length" class="tutor-actions">
                  <button v-for="choice in message.route.choices" :key="choice" type="button" class="secondary-button"
                    :disabled="tutorBusy" @click="chooseTutorIntent(choice)">{{ taskLabels[choice] }}</button>
                </div>
                <div v-if="message.action" class="tutor-actions">
                  <button type="button" class="secondary-button" :disabled="tutorBusy" @click="openTutorAction(message.action)">
                    {{ message.action.mode === 'mistakes' ? '打开错题复习' : message.action.page === 'generated' ? '打开资料出题' : '查看学习进度' }}
                  </button>
                </div>
                <details v-if="message.citations?.length" class="message-citations">
                  <summary>参考资料（{{ message.citations.length }}）</summary>
                  <ul><li v-for="(citation, citationIndex) in message.citations" :key="citationIndex"><strong>{{ citation.title }}</strong><p>{{ citation.excerpt }}</p></li></ul>
                </details>
              </article>
              <p v-if="tutorBusy" class="waiting-message" role="status">导师正在整理回答…</p>
            </div>
            <form class="tutor-form" @submit.prevent="askTutor">
              <label for="tutor-question" class="visually-hidden">问题</label>
              <textarea id="tutor-question" v-model="tutorDraft" rows="3" :maxlength="maxTutorLength" placeholder="输入你的问题" :disabled="!selectedLessonId || tutorBusy"></textarea>
              <button class="primary-button" type="submit" :disabled="!selectedLessonId || !tutorDraft.trim() || tutorBusy">发送问题 <span aria-hidden="true">↑</span></button>
              <p v-if="tutorError" class="status-error" role="alert">{{ tutorError }}</p>
            </form>
          </section>
        </template>

        <template v-else-if="page === 'materials'">
          <div class="page-heading"><h1>学习资料</h1><p>添加课程笔记或阅读摘录，供导师回答时检索和引用。</p></div>
          <div class="materials-layout">
            <form class="surface material-form" @submit.prevent="addMaterial">
              <h2>添加资料</h2>
              <label for="material-title">标题</label>
              <input id="material-title" v-model="materialTitle" maxlength="120" placeholder="例如：课后笔记" required />
              <label for="material-content">正文</label>
              <textarea id="material-content" v-model="materialContent" rows="8" :maxlength="maxMaterialLength" placeholder="粘贴文本内容" required></textarea>
              <label for="material-file">从文件填入正文</label>
              <input id="material-file" type="file" accept=".txt,.md,.markdown,text/plain,text/markdown" aria-describedby="material-file-help" :disabled="materialBusy || materialReading" @change="readMaterialFile" />
              <p id="material-file-help" class="file-help">UTF-8 编码的 TXT 或 Markdown，最多 {{ maxMaterialLength.toLocaleString('zh-CN') }} 个字符。</p>
              <button class="primary-button" type="submit" :disabled="materialBusy || materialReading || materialLoading || !materialTitle.trim() || !materialContent.trim()">保存资料</button>
              <p v-if="materialNotice" class="status-note" role="status">{{ materialNotice }}</p>
              <p v-if="materialActionError" class="status-error" role="alert">{{ materialActionError }}</p>
            </form>
            <section class="surface material-list" aria-labelledby="materials-title">
              <h2 id="materials-title">我的资料 <span>{{ materials.length }}</span></h2>
              <p v-if="materialLoading" role="status">正在载入资料…</p>
              <div v-else-if="materialLoadError"><p class="status-error" role="alert">{{ materialLoadError }}</p><button class="secondary-button" type="button" @click="loadMaterials">重试</button></div>
              <p v-else-if="!materials.length" class="muted-copy">还没有添加资料。</p>
              <article v-for="item in materials" :key="item.id" class="material-item">
                <h3>{{ item.title }}</h3><p>{{ item.preview }}</p>
                <div v-if="pendingDeletion === item.id" class="material-actions">
                  <button class="danger-button" type="button" :disabled="materialBusy" @click="removeMaterial(item.id)">确认删除</button>
                  <button class="secondary-button" type="button" :disabled="materialBusy" @click="pendingDeletion = ''">取消</button>
                </div>
                <button v-else class="text-link" type="button" :disabled="materialBusy" :aria-label="`删除${item.title}`" @click="pendingDeletion = item.id">删除</button>
              </article>
            </section>
          </div>
        </template>

        <template v-else-if="page === 'practice'">
          <div class="page-heading practice-heading"><div><h1>课后练习</h1><p>完成选择题，查看解析，再用闪卡回顾。</p></div><a href="#generated" class="text-link" @click="navigate('generated')">用我的资料出题 <span aria-hidden="true">→</span></a></div>
          <label class="surface practice-select">当前课节
            <select :value="selectedLessonId" :disabled="!lessonChoices.length || practiceBusy" @change="chooseLesson($event.target.value)">
              <option v-if="!lessonChoices.length" value="">暂无可选课节</option>
              <optgroup v-for="course in courses" :key="course.id" :label="course.title">
                <option v-for="item in course.lessons" :key="item.id" :value="item.id">{{ item.title }}</option>
              </optgroup>
            </select>
          </label>
          <p v-if="lessonLoading || courseLoading" class="empty-panel" role="status">正在载入练习…</p>
          <div v-else-if="lessonError || courseError" class="empty-panel"><p role="alert">{{ lessonError || courseError }}</p><button class="secondary-button" type="button" @click="courseError ? loadCourses() : loadLesson(selectedLessonId)">重试</button></div>
          <p v-else-if="!lesson" class="empty-panel">请选择一节课。</p>
          <div v-else class="practice-layout">
            <form class="surface practice-form" @submit.prevent="submitPractice">
              <div class="section-heading"><h2>选择题</h2><span v-if="lesson.questions.length" class="muted-copy">{{ answeredCount }}/{{ lesson.questions.length }} 已作答</span></div>
              <div v-if="practiceResult" class="practice-result" role="status"><strong>得分 {{ practiceResult.correct }} / {{ practiceResult.total }}</strong><span>练习记录已保存</span></div>
              <p v-if="!lesson.questions.length" class="muted-copy">这节课暂时没有练习题。</p>
              <fieldset v-for="(question, index) in lesson.questions" :key="question.id" class="practice-question" :disabled="practiceBusy || Boolean(practiceResult)">
                <legend><span>{{ index + 1 }}.</span> {{ question.prompt }}</legend>
                <label v-for="option in question.options" :key="option.id" :class="{ checked: practiceAnswers[question.id] === option.id }">
                  <input type="radio" :name="question.id" :value="option.id" :checked="practiceAnswers[question.id] === option.id" @change="setPracticeAnswer(question.id, option.id)" />{{ option.text }}
                </label>
                <div v-if="practiceFeedback[question.id]" :class="['question-feedback', { incorrect: !practiceFeedback[question.id].correct }]">
                  <strong>{{ practiceFeedback[question.id].correct ? '回答正确' : `正确答案为「${practiceFeedback[question.id].correct_option_text}」` }}</strong>
                  <p>{{ practiceFeedback[question.id].explanation }}</p>
                </div>
              </fieldset>
              <p v-if="practiceError" class="status-error" role="alert">{{ practiceError }}</p>
              <div v-if="lesson.questions.length" class="practice-actions">
                <button v-if="practiceResult" class="secondary-button" type="button" @click="resetPractice">再做一次</button>
                <button v-else class="primary-button" type="submit" :disabled="practiceBusy || answeredCount !== lesson.questions.length">{{ practiceBusy ? '提交中…' : '提交练习' }}</button>
              </div>
            </form>
            <section class="surface flashcard-section" aria-labelledby="flashcard-title">
              <h2 id="flashcard-title">复习闪卡</h2><p class="muted-copy">点击卡片翻面。</p>
              <p v-if="!lesson.flashcards.length" class="muted-copy">这节课暂时没有闪卡。</p>
              <button v-for="card in lesson.flashcards" :key="card.id" class="flashcard" type="button" :aria-pressed="Boolean(flipped[card.id])" @click="flipped[card.id] = !flipped[card.id]">
                <span>{{ flipped[card.id] ? '答案' : '问题' }}</span><strong>{{ flipped[card.id] ? card.back : card.front }}</strong><small aria-hidden="true">↻</small>
              </button>
            </section>
          </div>
        </template>

        <GeneratedQuiz v-else-if="page === 'generated'" :materials="materials" :materials-loading="materialLoading" :materials-error="materialLoadError" :draft="quizDraft"
          @open-materials="navigate('materials')" @reload-materials="loadMaterials" @open-review-evidence="openReviewEvidence" />

        <template v-else>
          <div class="page-heading"><h1>学习进度</h1><p>查看已练习的课节和每次测验的得分。</p></div>
          <p v-if="progressLoading" class="empty-panel" role="status">正在载入进度…</p>
          <div v-else-if="progressError" class="empty-panel"><p role="alert">{{ progressError }}</p><button class="secondary-button" type="button" @click="loadProgress">重试</button></div>
          <template v-else>
            <div class="progress-stats">
              <div class="surface progress-stat"><span>已练习课节</span><strong>{{ completedIds.size }} <small>/ {{ lessonCount }}</small></strong></div>
              <div class="surface progress-stat"><span>累计提交</span><strong>{{ progress.total_attempts }} <small>次</small></strong></div>
            </div>
            <section v-if="latestMissedAttempt" class="surface review-panel" aria-labelledby="review-title">
              <div><h2 id="review-title">回顾错题</h2><p>{{ lessonTitle(latestMissedAttempt.lesson_id) }} · 有 {{ latestMissedAttempt.total - latestMissedAttempt.correct }} 道错题可回顾</p></div>
              <div class="review-actions">
                <button class="secondary-button" type="button" :disabled="!lessonChoices.some((item) => item.id === latestMissedAttempt.lesson_id)" @click="reviewMisses">复习这节课</button>
                <button class="primary-button" type="button" @click="openTutorAction({ page: 'generated', mode: 'mistakes' })">根据错题出题 <span aria-hidden="true">→</span></button>
              </div>
            </section>
            <section class="surface attempt-list" aria-labelledby="attempt-title">
              <h2 id="attempt-title">练习记录</h2>
              <div v-if="!progress.attempts.length" class="attempt-empty"><p>提交一次练习后，成绩会显示在这里。</p><button class="primary-button" type="button" :disabled="!selectedLessonId" @click="navigate('practice')">开始练习</button></div>
              <details v-for="attempt in progress.attempts" :id="'practice-attempt-' + attempt.id" :key="attempt.id" class="attempt-item">
                <summary><span><strong>{{ lessonTitle(attempt.lesson_id) }}</strong><time :datetime="attempt.submitted_at">{{ formatDate(attempt.submitted_at) }}</time></span><span class="attempt-score">{{ attempt.correct }} / {{ attempt.total }}</span></summary>
                <ul><li v-for="item in attempt.items" :key="item.question_id"><strong>{{ item.prompt }}</strong><p>{{ item.correct ? '回答正确' : `正确答案为「${item.correct_option_text}」` }}。{{ item.explanation }}</p></li></ul>
              </details>
            </section>
          </template>
        </template>
      </main>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { education } from './api'
import { formatDate } from './dates'
import GeneratedQuiz from './GeneratedQuiz.vue'

const navigation = [
  { id: 'home', label: '学习首页', symbol: '⌂' },
  { id: 'courses', label: '课程学习', symbol: '▤' },
  { id: 'tutor', label: '学习导师', symbol: '✦' },
  { id: 'materials', label: '学习资料', symbol: '▱' },
  { id: 'practice', label: '课后练习', symbol: '✓' },
  { id: 'generated', label: '资料出题', symbol: '⊞' },
  { id: 'progress', label: '学习进度', symbol: '◔' }
]
const tutorModes = [
  { id: 'auto', label: '自动', description: '直接描述你想做的学习任务。', sample: '不要直接给答案，给我一点提示。' },
  { id: 'explain', label: '讲解', description: '按当前课程解释知识点和例子。', sample: '请总结这节课，并给我一个例子。' },
  { id: 'hint', label: '提示', description: '给出下一步思路，留出自己解题的空间。', sample: '请回顾这节课，给我一个解题提示。' },
  { id: 'review', label: '复习', description: '回顾重点，用问题检查自己的理解。', sample: '能帮我回顾这节课的重点，再给我一个自测问题吗？' }
]
const taskLabels = { explain: '讲解', hint: '提示', review: '复习', quiz: '出题', mistakes: '错题回顾' }
const routeSources = { rule: '规则匹配', template: '相似表达', context: '接续上轮', model: '模型判断' }
const courseSymbols = ['≋', '{ }', '✦']
const maxTutorLength = 2000
const maxMaterialLength = 12000
const lessonStorageKey = 'echomind.education.lesson'
const page = ref(getPage())
const pageLabel = computed(() => navigation.find((item) => item.id === page.value).label)
const quizDraft = ref(null)

const courses = ref([])
const courseLoading = ref(true)
const courseError = ref('')
const selectedLessonId = ref('')
const selectedCourse = computed(() => courses.value.find((course) => course.lessons.some((item) => item.id === selectedLessonId.value)))
const lessonChoices = computed(() => courses.value.flatMap((course) => course.lessons))
const lessonCount = computed(() => lessonChoices.value.length)
const lesson = ref(null)
const lessonLoading = ref(false)
const lessonError = ref('')
let lessonRequest = 0

const tutorMode = ref('auto')
const modeDetails = computed(() => tutorModes.find((item) => item.id === tutorMode.value))
const tutorDraft = ref('')
const tutorConversations = ref({})
const tutorKey = computed(() => `${selectedLessonId.value}:${tutorMode.value}`)
const tutorMessages = computed(() => tutorConversations.value[tutorKey.value] || [])
const tutorBusy = ref(false)
const tutorError = ref('')
const chatLog = ref(null)

const materials = ref([])
const materialLoading = ref(true)
const materialBusy = ref(false)
const materialReading = ref(false)
const materialLoadError = ref('')
const materialActionError = ref('')
const materialTitle = ref('')
const materialContent = ref('')
const materialNotice = ref('')
const pendingDeletion = ref('')

const answersByLesson = ref({})
const resultsByLesson = ref({})
const practiceBusy = ref(false)
const practiceError = ref('')
const flipped = ref({})
const practiceAnswers = computed(() => answersByLesson.value[selectedLessonId.value] || {})
const practiceResult = computed(() => resultsByLesson.value[selectedLessonId.value])
const answeredCount = computed(() => lesson.value?.questions.filter((question) => practiceAnswers.value[question.id]).length || 0)
const practiceFeedback = computed(() => Object.fromEntries((practiceResult.value?.items || []).map((item) => [item.question_id, item])))

const progress = ref({ completed_lessons: [], total_attempts: 0, attempts: [] })
const progressLoading = ref(true)
const progressError = ref('')
const completedIds = computed(() => new Set(progress.value.completed_lessons))
const latestMissedAttempt = computed(() => {
  const seen = new Set()
  for (const attempt of progress.value.attempts) {
    if (seen.has(attempt.lesson_id)) continue
    seen.add(attempt.lesson_id)
    if (attempt.correct < attempt.total) return attempt
  }
  return null
})

onMounted(() => {
  window.addEventListener('hashchange', syncPage)
  loadCourses()
  loadMaterials()
  loadProgress()
})
onUnmounted(() => window.removeEventListener('hashchange', syncPage))

function getPage() {
  return navigation.find((item) => item.id === window.location.hash.slice(1))?.id || 'home'
}

function syncPage() {
  const nextPage = getPage()
  if (page.value !== nextPage) navigate(nextPage, false)
}

function navigate(target, updateHash = true) {
  if (target !== 'generated') quizDraft.value = null
  page.value = target
  if (updateHash && window.location.hash !== `#${target}`) window.location.hash = target
  window.scrollTo(0, 0)
}

async function loadCourses() {
  courseLoading.value = true
  courseError.value = ''
  try {
    courses.value = await education.courses()
    const saved = localStorage.getItem(lessonStorageKey)
    const first = lessonChoices.value.find((item) => item.id === saved) || lessonChoices.value[0]
    if (first) chooseLesson(first.id)
  } catch (error) {
    courseError.value = error.message
  } finally {
    courseLoading.value = false
  }
}

function openCourse(course) {
  const target = course.lessons.find((item) => !completedIds.value.has(item.id)) || course.lessons[0]
  if (target) chooseLesson(target.id)
  navigate('courses')
}

function chooseLesson(id) {
  if (id === selectedLessonId.value) return
  selectedLessonId.value = id
  localStorage.setItem(lessonStorageKey, id)
  tutorError.value = ''
  practiceError.value = ''
  flipped.value = {}
  loadLesson(id)
}

async function loadLesson(id) {
  const request = ++lessonRequest
  lesson.value = null
  lessonLoading.value = true
  lessonError.value = ''
  try {
    const data = await education.lesson(id)
    if (lessonRequest === request) lesson.value = data
  } catch (error) {
    if (lessonRequest === request) lessonError.value = error.message
  } finally {
    if (lessonRequest === request) lessonLoading.value = false
  }
}

function askTutor() {
  return sendTutor(tutorDraft.value.trim(), tutorMode.value)
}

function chooseTutorIntent(intent) {
  const question = tutorMessages.value.at(-2)
  if (question?.role === 'user') return sendTutor(question.content, intent, true)
}

async function sendTutor(message, mode, replaceClarification = false) {
  if (!message || !selectedLessonId.value || tutorBusy.value) return
  const key = tutorKey.value
  const previous = tutorMessages.value
  const conversation = replaceClarification ? previous.slice(0, -2) : previous
  const history = conversation.slice(-6).map(({ role, content, mode }) => ({
    role, content: content.slice(0, maxTutorLength), mode
  }))
  const question = { role: 'user', content: message }
  tutorConversations.value[key] = [...conversation, question]
  if (!replaceClarification) tutorDraft.value = ''
  tutorError.value = ''
  tutorBusy.value = true
  scrollChat()
  try {
    const result = await education.tutor({ lesson_id: selectedLessonId.value, message, mode, history })
    tutorConversations.value[key].push({
      role: 'assistant',
      content: result.answer,
      source: result.source,
      citations: result.citations,
      mode: ['explain', 'hint', 'review'].includes(result.mode) ? result.mode : undefined,
      route: result.route,
      action: result.action
    })
  } catch (error) {
    tutorConversations.value[key] = previous
    if (!replaceClarification) tutorDraft.value = message
    tutorError.value = error.message
  } finally {
    tutorBusy.value = false
    scrollChat()
  }
}

function openTutorAction(action) {
  if (action.page === 'generated') {
    quizDraft.value = action
    navigate('generated')
  } else if (action.page === 'progress') {
    navigate('progress')
  }
}

async function openReviewEvidence(attemptId) {
  navigate('progress')
  if (!progress.value.attempts.some((attempt) => attempt.id === attemptId)) await loadProgress()
  await nextTick()
  const details = document.getElementById('practice-attempt-' + attemptId)
  if (details) {
    details.open = true
    details.querySelector('summary')?.focus()
  }
}

async function scrollChat() {
  await nextTick()
  chatLog.value?.scrollTo(0, chatLog.value.scrollHeight)
}

async function loadMaterials() {
  materialLoading.value = true
  materialLoadError.value = ''
  try {
    materials.value = await education.materials()
  } catch (error) {
    materialLoadError.value = error.message
  } finally {
    materialLoading.value = false
  }
}

async function addMaterial() {
  const title = materialTitle.value.trim()
  const content = materialContent.value.trim()
  if (!title || !content || materialBusy.value || materialReading.value || materialLoading.value) return
  materialBusy.value = true
  materialNotice.value = ''
  materialActionError.value = ''
  try {
    const item = await education.addMaterial({ title, content })
    materials.value = [item, ...materials.value.filter((entry) => entry.id !== item.id)]
    materialTitle.value = ''
    materialContent.value = ''
    materialNotice.value = '资料已保存。'
  } catch (error) {
    materialActionError.value = error.message
  } finally {
    materialBusy.value = false
  }
}

async function readMaterialFile(event) {
  const [file] = event.target.files
  event.target.value = ''
  if (!file) return
  materialNotice.value = ''
  materialActionError.value = ''
  materialReading.value = true
  try {
    const extension = /\.(?:txt|md|markdown)$/i
    if (!extension.test(file.name)) throw new Error('请选择 TXT 或 Markdown 文件。')
    if (file.size > maxMaterialLength * 4 + 3) throw new Error('文件超过正文长度上限。')
    const content = (await file.text()).trim()
    if (!content) throw new Error('文件中没有可保存的文字。')
    if (content.length > maxMaterialLength) throw new Error('文件超过正文长度上限。')
    materialContent.value = content
    if (!materialTitle.value.trim()) materialTitle.value = file.name.replace(extension, '').slice(0, 120)
    materialNotice.value = '文件内容已填入正文，可以修改后保存。'
  } catch (error) {
    materialActionError.value = error.message
  } finally {
    materialReading.value = false
  }
}

async function removeMaterial(id) {
  if (materialBusy.value) return
  materialBusy.value = true
  materialNotice.value = ''
  materialActionError.value = ''
  try {
    await education.deleteMaterial(id)
    materials.value = materials.value.filter((item) => item.id !== id)
    pendingDeletion.value = ''
    materialNotice.value = '资料已删除。'
  } catch (error) {
    materialActionError.value = error.message
  } finally {
    materialBusy.value = false
  }
}

function setPracticeAnswer(questionId, optionId) {
  answersByLesson.value[selectedLessonId.value] = { ...practiceAnswers.value, [questionId]: optionId }
}

function resetPractice() {
  delete answersByLesson.value[selectedLessonId.value]
  delete resultsByLesson.value[selectedLessonId.value]
  practiceError.value = ''
}

async function submitPractice() {
  if (!lesson.value?.questions.length || answeredCount.value !== lesson.value.questions.length || practiceBusy.value) return
  const id = selectedLessonId.value
  practiceBusy.value = true
  practiceError.value = ''
  try {
    resultsByLesson.value[id] = await education.practice({ lesson_id: id, answers: practiceAnswers.value })
    await loadProgress()
  } catch (error) {
    if (selectedLessonId.value === id) practiceError.value = error.message
  } finally {
    practiceBusy.value = false
  }
}

async function loadProgress() {
  progressLoading.value = true
  progressError.value = ''
  try {
    progress.value = await education.progress()
  } catch (error) {
    progressError.value = error.message
  } finally {
    progressLoading.value = false
  }
}

function reviewMisses() {
  const attempt = latestMissedAttempt.value
  chooseLesson(attempt.lesson_id)
  answersByLesson.value[attempt.lesson_id] = Object.fromEntries(
    attempt.items.map((item) => [item.question_id, item.selected_option_id])
  )
  resultsByLesson.value[attempt.lesson_id] = attempt
  navigate('practice')
}

function completedIn(course) {
  return course.lessons.filter((item) => completedIds.value.has(item.id)).length
}

function lessonTitle(id) {
  return lessonChoices.value.find((item) => item.id === id)?.title || id
}

</script>
