import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { WheelCaptureFile, WheelConfig, WheelState } from '@/utils/wheel-telemetry'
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
  const settings = ref<WheelConfig>({ algorithm: 'DEFLATE', level: 6, capture: 'JSONL', timing: 'FIXED30', loop: false, externalEnabled: true, udpHost: '127.0.0.1', udpPort: 19031, sourceMode: 'REPLAY', listenHost: '0.0.0.0', listenPort: 9010, strategyMode: 'MANUAL' })
  const state = ref<WheelState | null>(null), algorithms = ref<Algorithm[]>([]), connectionError = ref(''), actionError = ref(''), busy = ref(false)
  const captureFiles = ref<WheelCaptureFile[]>([]), uploadMessage = ref(''), uploading = ref(false)
  const selectedCapture = computed(() => captureFiles.value.find(c => c.id === settings.value.capture))
  const error = computed(() => actionError.value || connectionError.value)
  let timer: ReturnType<typeof setTimeout> | undefined, closed = false, initialized = false
  const active = computed(() => ['RUNNING', 'DRAINING', 'STOPPING'].includes(state.value?.phase || ''))
  const algorithm = computed(() => algorithms.value.find(a => a.name === settings.value.algorithm))
  const levels = computed(() => algorithm.value ? Array.from({ length: algorithm.value.maxLevel - algorithm.value.minLevel + 1 }, (_, i) => i + algorithm.value!.minLevel) : [6])
  async function loadOptions() {
    const options = await wheelApi<{ algorithms: Algorithm[]; captureFiles: WheelCaptureFile[] }>('options')
    algorithms.value = options.algorithms; captureFiles.value = options.captureFiles
  }
  watch(selectedCapture, c => { if (c && !c.hasCaptureTime) settings.value.timing = 'FIXED30' })
  async function uploadCapture(file: File) {
    if (busy.value || active.value) return
    actionError.value = ''; uploadMessage.value = ''
    if (!/\.(jsonl|ndjson|pcap|pcapng)$/i.test(file.name)) { actionError.value = '请选择JSONL、NDJSON、PCAP或PCAPNG文件'; return }
    if (!file.size || file.size > 64 * 1024 * 1024) { actionError.value = '抓包文件需要非空，最大64 MiB'; return }
    busy.value = true; uploading.value = true
    try {
      const data = new FormData(); data.append('file', file)
      const response = await fetch('/api/wheel/replay/captures', { method: 'POST', body: data, signal: AbortSignal.timeout(120000) })
      const result = await response.json()
      if (!response.ok) throw Error(result.message || `HTTP ${response.status}`)
      const entry = result as WheelCaptureFile
      settings.value.capture = entry.id
      if (!entry.hasCaptureTime) settings.value.timing = 'FIXED30'
      await loadOptions()
      uploadMessage.value = `已导入 ${entry.name} · ${entry.frames} 帧${entry.skippedPackets ? ` · 过滤 ${entry.skippedPackets} 条非遥测记录` : ''}`
    } catch (e) { actionError.value = String(e) }
    finally { busy.value = false; uploading.value = false }
  }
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
      try { await loadOptions() }
      catch (e) { connectionError.value = String(e) }
    }
    if (!closed) refresh()
  })
  onBeforeUnmount(() => { closed = true; if (timer) clearTimeout(timer) })
  return { state, settings, algorithms, active, algorithm, levels, error, busy, act, chooseAlgorithm, captureFiles, selectedCapture, uploadMessage, uploading, uploadCapture }
}
