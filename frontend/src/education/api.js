const workspaceKey = 'echomind.education.workspace'
const backend = (import.meta.env.VITE_JAVA_API_URL || '/api/java').replace(/\/+$/, '')
const base = `${backend}/education`

function getWorkspaceId() {
  const saved = localStorage.getItem(workspaceKey)
  if (saved && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(saved)) return saved

  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  const id = `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
  localStorage.setItem(workspaceKey, id)
  return id
}

async function request(path, { method = 'GET', body, showServiceDetail = false } = {}) {
  let response
  try {
    response = await fetch(`${base}${path}`, {
      method,
      headers: body ? { 'Content-Type': 'application/json' } : undefined,
      body: body ? JSON.stringify(body) : undefined
    })
  } catch {
    throw new Error('连接学习服务失败，请检查 Java 服务后重试。')
  }

  if (response.status === 204) return null
  const result = await response.json().catch(() => null)
  if (!response.ok) {
    const detail = typeof result?.detail === 'string' ? result.detail : result?.message
    const exposeDetail = response.status < 500 || (showServiceDetail && [502, 503].includes(response.status))
    const fallback = response.status >= 500 ? '学习服务暂时不可用，请稍后重试。' : `请求未完成（${response.status}）`
    const message = (exposeDetail && detail) || fallback
    const error = new Error(message)
    error.status = response.status
    throw error
  }
  if (result === null) throw new Error('学习服务返回了无法读取的数据。')
  return result
}

function workspace(path, options) {
  return request(`/workspaces/${getWorkspaceId()}${path}`, options)
}

export const education = {
  courses: () => request('/courses'),
  lesson: (id) => request(`/lessons/${encodeURIComponent(id)}`),
  materials: () => workspace('/materials'),
  addMaterial: (body) => workspace('/materials', { method: 'POST', body }),
  deleteMaterial: (id) => workspace(`/materials/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  tutor: (body) => workspace('/tutor', { method: 'POST', body }),
  practice: (body) => workspace('/practice', { method: 'POST', body }),
  progress: () => workspace('/progress'),
  quizCapabilities: () => workspace('/generated-quizzes/capabilities'),
  generateQuiz: (body) => workspace('/generated-quizzes', { method: 'POST', body, showServiceDetail: true }),
  generatedQuizzes: () => workspace('/generated-quizzes'),
  generatedQuiz: (id) => workspace(`/generated-quizzes/${encodeURIComponent(id)}`),
  generatedQuizAttempts: (id) => workspace(`/generated-quizzes/${encodeURIComponent(id)}/attempts`),
  gradeGeneratedQuiz: (id, answers) => workspace(`/generated-quizzes/${encodeURIComponent(id)}/attempts`, {
    method: 'POST',
    body: { answers }
  })
}
