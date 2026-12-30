import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { loadLearning } from '../learning.js'
import { getToken } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'
import { useCourseLoader } from './courseLoader.js'

export function useLearningFeed(router, period = ref('本学期')) {
  const scope = useCourseLoader(router)
  const bundle = ref(null)
  const listError = ref('')
  const listing = ref(false)
  let current

  async function refresh() {
    const token = getToken()
    const courses = scope.visibleCourses.value
    if (!token || scope.loading.value) return
    current?.abort()
    const request = new AbortController()
    current = request
    if (courses.length === 0) {
      bundle.value = { attempts: [], records: [], failedMaterials: [], statistics: [], materialUsage: [], failures: [], loadedPeriod: period.value }
      listError.value = ''
      listing.value = false
      return
    }
    listing.value = true
    listError.value = ''
    try {
      const next = await loadLearning(token, courses, request.signal, period.value)
      if (current !== request || token !== getToken()) return
      bundle.value = next
      listError.value = next.failures[0] || ''
    } catch (error) {
      if (current !== request || token !== getToken()) return
      if (error.name === 'AbortError') return
      if (await redirectIfUnauthorized(error, router, token)) return
      // Keep the last successful board visible when a refresh fails.
      if (!bundle.value) {
        bundle.value = { attempts: [], records: [], failedMaterials: [], statistics: [], materialUsage: [], failures: [] }
      }
      listError.value = error.message || '学习记录加载失败'
    } finally {
      if (current === request) {
        current = undefined
        listing.value = false
      }
    }
  }

  watch([scope.visibleCourses, scope.loading, period], () => {
    if (!scope.loading.value) refresh()
  }, { deep: true, immediate: true })

  onBeforeUnmount(() => {
    current?.abort()
    current = undefined
  })

  onMounted(() => {
    scope.load()
  })

  return { ...scope, bundle, listError, listing, refresh }
}
