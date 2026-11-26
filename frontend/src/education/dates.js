const timestampFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })

export function formatDate(time) {
  const date = new Date(time)
  return Number.isNaN(date.getTime()) ? time : timestampFormat.format(date)
}
