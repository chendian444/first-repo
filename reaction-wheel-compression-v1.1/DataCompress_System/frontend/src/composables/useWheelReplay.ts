import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { WheelConfig, WheelState } from '@/utils/wheel-telemetry'
interface Algorithm { name: string; minLevel: number; maxLevel: number; defaultLevel: number; supportsLevel: boolean }
export async function wheelApi<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const response = await fetch('/api/wheel/replay/' + path, {
    method, headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000)
  })
  const data = await response.json()
  if (!response.ok || data.error) throw Error(data.message || data.error || `HTTP ${response.status}`)
  return data
}
export function useWheelReplay(receiverOnly = false) {
  const settings = ref<WheelConfig>({ algorithm: 'DEFLATE', level: 6, capture: 'JSONL', timing: 'FIXED30', loop: false, externalEnabled: true, udpHost: '127.0.0.1', udpPort: 19031, sourceMode: 'REPLAY', listenHost: '0.0.0.0', listenPort: 8008, strategyMode: 'MANUAL' })
  const state = ref<WheelState | null>(null), algorithms = ref<Algorithm[]>([]), connectionError = ref(''), actionError = ref(''), busy = ref(false)
  const error = computed(() => actionError.value || connectionError.value)
  let timer: ReturnType<typeof setTimeout> | undefined, closed = false, initialized = false
  const active = computed(() => ['RUNNING', 'DRAINING', 'STOPPING'].includes(state.value?.phase || ''))
  const algorithm = computed(() => algorithms.value.find(a => a.name === settings.value.algorithm))
  const levels = computed(() => algorithm.value ? Array.from({ length: algorithm.value.maxLevel - algorithm.value.minLevel + 1 }, (_, i) => i + algorithm.value!.minLevel) : [6])
  async function refresh() {
    try {
      const next = await wheelApi<WheelState>('status')
      if (closed) return
      state.value = next
      if (!initialized) { settings.value = { ...next.config, externalEnabled: receiverOnly ? next.config.externalEnabled : true }; initialized = true }
      connectionError.value = ''
    } catch (e) { if (!closed) connectionError.value = String(e) }
    finally { if (!closed) timer = setTimeout(refresh, 500) }
  }
  async function act(action: 'start' | 'stop' | 'config') {
    busy.value = true; actionError.value = ''
    try {
      if (action !== 'stop') { settings.value.externalEnabled = true; await wheelApi('config', 'PUT', settings.value) }
      if (action !== 'config') state.value = await wheelApi<WheelState>(action, 'POST')
    } catch (e) { actionError.value = String(e) }
    finally { busy.value = false }
  }
  function chooseAlgorithm() { settings.value.level = algorithm.value?.defaultLevel ?? 0 }
  onMounted(async () => {
    if (!receiverOnly) {
      try { algorithms.value = (await wheelApi<{ algorithms: Algorithm[] }>('options')).algorithms }
      catch (e) { connectionError.value = String(e) }
    }
    if (!closed) refresh()
  })
  onBeforeUnmount(() => { closed = true; if (timer) clearTimeout(timer) })
  return { state, settings, algorithms, active, algorithm, levels, error, busy, act, chooseAlgorithm }
}
