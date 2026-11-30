import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
export function useTablePages<T>(rows: Ref<T[]>) {
  const container = ref<HTMLElement>(), page = ref(0), pageSize = ref(3)
  const pageCount = computed(() => Math.max(1, Math.ceil(rows.value.length / pageSize.value)))
  const shown = computed(() => rows.value.slice(page.value * pageSize.value, (page.value + 1) * pageSize.value))
  let observer: ResizeObserver | undefined, lastWidth = 0, rowHeight = 40
  function measure() {
    const el = container.value; if (!el) return
    if (lastWidth !== el.clientWidth) { lastWidth = el.clientWidth; rowHeight = 40 }
    rowHeight = Math.max(rowHeight, ...Array.from(el.querySelectorAll('tbody tr')).map(row => row.getBoundingClientRect().height))
    const header = el.querySelector('thead')?.getBoundingClientRect().height || 37
    pageSize.value = Math.max(1, Math.floor((el.clientHeight - header) / rowHeight))
  }
  function observe() { observer?.disconnect(); if (container.value) { observer = new ResizeObserver(measure); observer.observe(container.value); measure() } }
  watch(shown, () => nextTick(measure)); watch(container, observe); watch(pageCount, () => { page.value = Math.min(page.value, pageCount.value - 1) })
  onMounted(() => nextTick(observe)); onBeforeUnmount(() => observer?.disconnect())
  return { container, page, pageSize, pageCount, shown }
}
