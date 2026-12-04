import { onBeforeUnmount, onMounted, ref } from 'vue'

export function useWideScreen(minWidth = 1100) {
  const isWide = ref(window.innerWidth >= minWidth)

  function update() {
    isWide.value = window.innerWidth >= minWidth
  }

  onMounted(() => {
    update()
    window.addEventListener('resize', update)
  })

  onBeforeUnmount(() => {
    window.removeEventListener('resize', update)
  })

  return isWide
}