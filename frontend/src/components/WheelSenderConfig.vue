<script setup lang="ts">
import PanelTitle from '@/components/PanelTitle.vue'
import { useWheelReplay } from '@/composables/useWheelReplay'
import { phaseLabel } from '@/utils/wheel-telemetry'
const { state, settings, algorithms, active, algorithm, levels, error, busy, act, chooseAlgorithm } = useWheelReplay()
defineEmits<{ file: []; folder: [] }>()
</script>
<template>
  <PanelTitle title="发送端配置" />
  <div class="task-form-head"><span>传输任务配置</span><b>{{ phaseLabel(state?.phase) }}</b></div>
  <div class="task-form stream-sender-form">
    <label><span>发送数据包</span><input type="text" value="动量轮遥测" readonly /></label>
    <div class="file-select-row package-pick-row"><button type="button" class="file-pick-button" :disabled="active" @click="$emit('file')">选择文件</button><button type="button" class="file-pick-button" :disabled="active" @click="$emit('folder')">选择文件夹</button></div>
    <label><span>数据源</span><select v-model="settings.sourceMode" :disabled="active"><option value="REPLAY">抓包回放</option><option value="LIVE_UDP">实物 UDP</option></select></label>
    <label><span>压缩控制模式</span><select v-model="settings.strategyMode"><option value="AUTO">自动控制</option><option value="MANUAL">手动控制</option></select></label>
    <label><span>压缩算法</span><select v-model="settings.algorithm" :disabled="settings.strategyMode === 'AUTO'" @change="chooseAlgorithm"><option v-for="item in algorithms" :key="item.name" :value="item.name">{{ item.name }}</option></select></label>
    <div class="form-split"><label><span>压缩等级</span><select v-model.number="settings.level" :disabled="settings.strategyMode === 'AUTO' || !algorithm?.supportsLevel"><option v-for="level in levels" :key="level" :value="level">等级 {{ level }}</option></select></label><label><span>调度优先级</span><input value="高" readonly /></label></div>
    <RouterLink to="/wheel" class="sender-source-link">数据源配置</RouterLink>
  </div>
  <dl class="config-list"><dt>数据包</dt><dd>动量轮遥测</dd><dt>原始大小</dt><dd>{{ ((state?.rawBytes || 0) / 1024).toFixed(2) }} KB</dd><dt>压缩算法</dt><dd>{{ state?.lastPacket?.algorithm || '—' }}</dd><dt>调度优先级</dt><dd>高</dd></dl>
  <div v-if="error" class="toast-message error">{{ error }}</div>
  <div class="task-actions"><button v-if="!active" type="button" class="primary-action" :disabled="busy" @click="act('start')">▶ 开始传输</button><button v-else type="button" class="primary-action" :disabled="busy" @click="act('config')">应用配置</button><div class="sub-actions"><button :disabled="!active || busy" @click="act('stop')">停止传输</button><RouterLink to="/wheel" class="sender-source-link">实时遥测</RouterLink></div></div>
</template>
