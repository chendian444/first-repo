export interface WheelCaptureFile {
  id: string; name: string; format: string; bytes: number; frames: number; durationMs: number
  fixed30DurationMs: number; importedAt: number; builtin: boolean; skippedPackets: number
  hasCaptureTime: boolean; sha256: string; statusSchema?: string
}
export interface WheelConfig {
  algorithm: string; level: number; capture: string; timing: string; loop: boolean
  externalEnabled: boolean; udpHost: string; udpPort: number; sourceMode: string
  listenHost: string; listenPort: number; strategyMode: string
}
export interface WheelFrame {
  ordinal: number; loopIndex: number; captureUnixMs: number | null
  receivedUnixMs?: number; replayElapsedMs?: number; statusSchema?: string; rawStatusJson?: string; origin?: string; status: Record<string, number | string | boolean>
}
export interface WheelPacket {
  packetSeq: number; algorithm: string; level: number; sampleCount: number
  rawBytes: number; compressedBytes: number; windowStartUnixMs: number; windowEndUnixMs: number
  destinationHost?: string; destinationPort?: number; crc32: string; udpBytes?: number; receivedUnixMs?: number
}
export interface RecordingEvent { time: string; type: string; message: string }
export interface WheelRecording {
  runId?: string; name?: string; sourceFrames?: number; receivedFrames?: number
  packets?: number; download?: string; events?: RecordingEvent[]
}
export interface WheelState {
  runtimeRole: string; phase: string; runId: string; online: boolean; sourceValid: boolean
  config: WheelConfig; sourceSent: number; inputAccepted: number; decodedFrames: number
  packetsSent: number; packetsReceived: number; sourceBytes: number; rawBytes: number
  compressedBytes: number; udpBytes: number; externalSent: number; errors: number; error: string
  compressMs: number; lastIntervalMs: number; bufferedFrames: number; latest: WheelFrame | null
  lastPacket: WheelPacket | null; history: WheelFrame[]; packetHistory: WheelPacket[]
  inputPort: number; receivePort: number; transferTaskId: string; inflightWindows: number
  senderRecording: WheelRecording; receiverRecording: WheelRecording; sourceCapture?: WheelCaptureFile | null
}
export const wheelFields = [
  { key: 'type', name: '报文类型', unit: '' },
  { key: 'seq', name: 'ESP32上报序号', unit: 'uint32' },
  { key: 'up_ms', name: 'ESP32运行时间', unit: 'ms' },
  { key: 'age_ms', name: '主控数据年龄', unit: 'ms' },
  { key: 'valid', name: '主控帧有效', unit: '' },
  { key: 'gx', name: '角速度 X', unit: '°/s' },
  { key: 'gy', name: '角速度 Y', unit: '°/s' },
  { key: 'gz', name: '角速度 Z', unit: '°/s' },
  { key: 'ax', name: '融合倾角 X', unit: '°' },
  { key: 'ay', name: '融合倾角 Y', unit: '°' },
  { key: 'm1', name: 'M1 转速', unit: 'rpm' },
  { key: 'm2', name: 'M2 转速', unit: 'rpm' },
  { key: 'm3', name: 'M3 转速', unit: 'rpm' },
  { key: 'iq1', name: 'M1 转矩电流', unit: 'A' },
  { key: 'iq2', name: 'M2 转矩电流', unit: 'A' },
  { key: 'iq3', name: 'M3 转矩电流', unit: 'A' },
  { key: 'pid1', name: 'M1 PID 输出', unit: '' },
  { key: 'pid2', name: 'M2 PID 输出', unit: '' },
  { key: 'pid3', name: 'M3 PID 输出', unit: '' },
  { key: 'rcx', name: 'Rc.x 反馈', unit: '' },
  { key: 'rcy', name: 'Rc.y 反馈', unit: '' }
] as const
export const nativeWheelFields = [
  ...wheelFields.slice(0, 5),
  { key: 'gx', name: '角速度 X（gx）', unit: '°/s' },
  { key: 'gy', name: '角速度 Y（gy）', unit: '°/s' },
  { key: 'gz', name: '角速度 Z（gz）', unit: '°/s' },
  { key: 'angx', name: '轨道系航迹偏角（angx）', unit: '°' },
  { key: 'angy', name: '轨道系航迹倾角（angy）', unit: '°' },
  { key: 'vq1', name: 'M1 Vq（vq1）', unit: '归一化' },
  { key: 'vq2', name: 'M2 Vq（vq2）', unit: '归一化' },
  { key: 'vq3', name: 'M3 Vq（vq3）', unit: '归一化' },
  { key: 'iq1', name: 'M1 转矩电流（iq1）', unit: 'A' },
  { key: 'iq2', name: 'M2 转矩电流（iq2）', unit: 'A' },
  { key: 'iq3', name: 'M3 转矩电流（iq3）', unit: 'A' },
  { key: 'spdx', name: 'M1 转速（spdx）', unit: 'rpm' },
  { key: 'spdy', name: 'M2 转速（spdy）', unit: 'rpm' },
  { key: 'spdz', name: 'M3 转速（spdz）', unit: 'rpm' },
  { key: 'trim', name: '内部偏置（trim）', unit: '' },
  { key: 'vbat', name: '电池输入电压（vbat）', unit: 'V' }
]
export const finalWheelFields = [
  ...wheelFields.slice(0, 5),
  { key: 'gx', name: '角速度 X（gx）', unit: '°/s' },
  { key: 'gy', name: '角速度 Y（gy）', unit: '°/s' },
  { key: 'gz', name: '角速度 Z（gz）', unit: '°/s' },
  { key: 'rpm1', name: 'M1 转速（rpm1）', unit: 'rpm' },
  { key: 'rpm2', name: 'M2 转速（rpm2）', unit: 'rpm' },
  { key: 'rpm3', name: 'M3 转速（rpm3）', unit: 'rpm' },
  { key: 'iq1', name: 'M1 转矩电流（iq1）', unit: 'A' },
  { key: 'iq2', name: 'M2 转矩电流（iq2）', unit: 'A' },
  { key: 'iq3', name: 'M3 转矩电流（iq3）', unit: 'A' },
  { key: 'vq1', name: 'M1 Vq（vq1）', unit: '归一化' },
  { key: 'vq2', name: 'M2 Vq（vq2）', unit: '归一化' },
  { key: 'vq3', name: 'M3 Vq（vq3）', unit: '归一化' },
  { key: 'cmd1', name: '期望姿态角 X（cmd1）', unit: '°' },
  { key: 'cmd2', name: '期望姿态角 Y（cmd2）', unit: '°' },
  { key: 'cmd3', name: '期望姿态角 Z（cmd3）', unit: '°' },
  { key: 'vbat', name: '电池输入电压（vbat）', unit: 'V' }
]
export function fieldsFor(frame?: WheelFrame | null, schema?: string) {
  if (frame) return Object.prototype.hasOwnProperty.call(frame.status, 'cmd1') ? finalWheelFields : Object.prototype.hasOwnProperty.call(frame.status, 'vbat') ? nativeWheelFields : wheelFields
  return schema === 'cubli.status.legacy21' ? wheelFields : schema === 'cubli.status.native21' ? nativeWheelFields : finalWheelFields
}
export const signalFields = [...wheelFields.slice(5), ...nativeWheelFields.slice(5), ...finalWheelFields.slice(5)]
export function commandAngle(code: number, axis: number): number | null {
  if (!Number.isFinite(code) || code < -127 || code > 128 || ![1, 2, 3].includes(axis)) return null
  return code === 0 ? 0 : code / (code < 0 ? 127 : 128) * (axis === 2 ? 180 : 6.5)
}
export function commandAxis(key: string) { return /^cmd[123]$/.test(key) ? Number(key.slice(-1)) : 0 }
export function rawCommandValue(frame: WheelFrame | null | undefined, key: string) {
  const value = frame?.status[key]
  return commandAxis(key) && typeof value === 'number' ? Object.is(value, -0) ? '-0' : String(value) : '—'
}
export function signalValue(frame: WheelFrame, key: string) {
  if (!validFrame(frame) || typeof frame.status[key] !== 'number') return NaN
  const value = Number(frame.status[key]), axis = commandAxis(key)
  return axis ? commandAngle(value, axis) ?? NaN : value
}
export function validFrame(frame: WheelFrame) {
  return frame.status.valid === true && Number(frame.status.age_ms) >= 0 && Number(frame.status.age_ms) < 200
}
export function fieldValue(frame: WheelFrame | null | undefined, key: string) {
  const v = frame?.status[key]
  if (v === undefined) return '—'
  if (frame && !validFrame(frame) && signalFields.some(f => f.key === key)) return '无效'
  if (commandAxis(key) && typeof v === 'number') { const degrees = commandAngle(v, commandAxis(key)); return degrees === null ? '原码超范围' : degrees.toFixed(4) }
  if (typeof v !== 'number' || (frame && Object.prototype.hasOwnProperty.call(frame.status, 'vbat'))) return String(v)
  return ['seq', 'up_ms', 'age_ms'].includes(key) ? String(v) : v.toFixed(key.startsWith('m') ? 2 : 3)
}
export function fieldHex(frame: WheelFrame | null | undefined, key: string) {
  const v = frame?.status[key]
  if (typeof v === 'boolean') return v ? '0x01' : '0x00'
  if (typeof v !== 'number') return '—'
  if (['seq', 'up_ms', 'age_ms'].includes(key)) return '0x' + (v >>> 0).toString(16).padStart(8, '0')
  const view = new DataView(new ArrayBuffer(4)); view.setFloat32(0, v, false)
  return '0x' + view.getUint32(0, false).toString(16).padStart(8, '0')
}
export function compressionRatio(packet: WheelPacket | null | undefined) {
  return packet && packet.rawBytes > 0 ? (100 * packet.compressedBytes / packet.rawBytes).toFixed(2) + '%' : '—'
}
export function phaseLabel(phase?: string) {
  return ({ IDLE: '准备就绪', RUNNING: '传输中', DRAINING: '处理尾窗', STOPPING: '停止中', STOPPED: '已停止', COMPLETED: '已完成', COMPLETED_WITH_GAPS: '存在缺口', FAILED: '传输失败', LISTENING: '监听中', RECEIVING: '接收中', STALE: '数据陈旧' } as Record<string, string>)[phase || 'IDLE'] || phase
}
export function frameLabels(frames: WheelFrame[]) {
  return frames.map(frame => (frame.origin === 'REPLAY' ? (frame.replayElapsedMs === undefined ? frame.ordinal / 30 : frame.replayElapsedMs / 1000) : Number(frame.status.up_ms) / 1000).toFixed(1) + 's')
}
