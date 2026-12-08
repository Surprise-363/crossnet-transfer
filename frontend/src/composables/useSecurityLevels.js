import { ref } from 'vue'
import { securityLevelApi } from '../api'

// 模块级共享缓存：整个会话只请求一次 /api/security-levels，管理端变更后可 refresh 强制刷新
const levels = ref([])
let loadPromise = null

/**
 * 数据密级选项：创建任务/批量时使用；label 用于任务/批次标签回退展示。
 */
export function useSecurityLevels() {
  function load(force = false) {
    if (loadPromise && !force) return loadPromise
    loadPromise = securityLevelApi
      .options()
      .then((data) => {
        levels.value = Array.isArray(data) ? data : []
        return levels.value
      })
      .catch((error) => {
        loadPromise = null
        throw error
      })
    return loadPromise
  }

  function refresh() {
    return load(true)
  }

  /** 密级名称；未配置时回退 code。 */
  function label(code) {
    if (!code) return '-'
    const found = levels.value.find((item) => item.code === code)
    return found ? found.name : code
  }

  /** 下拉展示：名称 + 留存天数（0 表示永久）。 */
  function optionLabel(level) {
    if (!level) return ''
    return level.retentionDays > 0
      ? `${level.name}（留存 ${level.retentionDays} 天）`
      : `${level.name}（永久留存）`
  }

  /** 默认密级：优先 B（内部），否则取排序首项。 */
  function defaultCode() {
    if (!levels.value.length) return ''
    return levels.value.some((item) => item.code === 'B') ? 'B' : levels.value[0].code
  }

  function find(code) {
    return levels.value.find((item) => item.code === code) || null
  }

  return { levels, load, refresh, label, optionLabel, defaultCode, find }
}