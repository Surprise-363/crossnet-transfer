import { ref } from 'vue'
import { zoneApi } from '../api'

// 模块级共享缓存：整个会话只请求一次 /api/zones，管理端变更后可 refresh 强制刷新
const zones = ref([])
let loadPromise = null

export function useZones() {
  function load(force = false) {
    if (loadPromise && !force) return loadPromise
    loadPromise = zoneApi
      .list()
      .then((data) => {
        zones.value = Array.isArray(data) ? data : []
        return zones.value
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

  function label(code) {
    if (!code) return '-'
    const found = zones.value.find((item) => item.code === code)
    return found ? found.name : code
  }

  return { zones, load, refresh, label }
}