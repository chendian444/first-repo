<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useTablePages } from '@/composables/useTablePages'
import { useRouter } from 'vue-router'
import LineChart from '@/components/LineChart.vue'
import NetworkPredictionChart from '@/components/NetworkPredictionChart.vue'
import PanelTitle from '@/components/PanelTitle.vue'
import { dashboardApi } from '@/api/dashboard'
import type { StrategyDashboard, TransferTaskItem } from '@/types/dashboard'

const router = useRouter()
const data = ref<StrategyDashboard | null>(null)
const tasks = ref<TransferTaskItem[]>([])
const { container: queueContainer, page, pageCount, shown: shownTasks } = useTablePages(tasks)
const message = ref('')
let timer: number | undefined

const trend = computed(() => data.value?.compressionTrend || [])
const ratioLabels = computed(() => trend.value.map(p => `${(p.elapsedMillis / 1000).toFixed(1)}s`))
const ratios = computed(() => trend.value.map(p => p.ratio))
const currentRatio = computed(() => ratios.value.length ? ratios.value[ratios.value.length - 1]!.toFixed(2) + '%' : '—')
const averageRatio = computed(() => ratios.value.length ? (ratios.value.reduce((a, b) => a + b, 0) / ratios.value.length).toFixed(2) + '%' : '—')
const ratioYMax = computed(() => Math.ceil(Math.max(100, ...ratios.value) / 10) * 10)

function priorityText(task: TransferTaskItem) {
  return ({ CRITICAL: '高', IMPORTANT: '中', NORMAL: '低' } as Record<string, string>)[task.priority?.priority || ''] || task.priority?.priority || '—'
}

function algorithmText(task: TransferTaskItem) {
  return String(task.currentDecision?.algorithm || 'AUTO').toUpperCase()
}

async function openTask(taskId: string) {
  try {
    await dashboardApi.selectTask(taskId)
    await router.push({ name: 'transmission', query: { task: taskId } })
  } catch (error) {
    message.value = error instanceof Error ? error.message : '无法切换到任务进程'
  }
}

async function load() {
  try {
    const [strategy, queue] = await Promise.all([
      dashboardApi.strategy(),
      dashboardApi.transferTasks()
    ])
    data.value = strategy
    tasks.value = queue
    message.value = ''
  } catch (error) {
    message.value = error instanceof Error ? error.message : '无法获取策略分析数据'
  }
}

onMounted(async () => { await load(); timer = window.setInterval(load, 1000) })
onBeforeUnmount(() => { if (timer) window.clearInterval(timer) })
</script>

<template>
  <section class="page-view strategy-page" v-if="data">
    <div v-if="message" class="toast-message error">{{ message }}</div>

    <div class="strategy-grid">
      <section class="panel strategy-chart-panel network-panel">
        <PanelTitle title="网络速率预测对比" icon="⌁" />
        <NetworkPredictionChart :points="data.networkForecast.points" />
        <div class="forecast-metrics">
          <div v-for="item in data.networkForecast.metrics" :key="item.label"><span>{{ item.label }}</span><b>{{ item.value }}</b></div>
        </div>
      </section>

      <section class="panel strategy-chart-panel compression-trend-panel">
        <PanelTitle title="压缩率随时间变化" icon="〽" />
        <LineChart :labels="ratioLabels" :series="[{ name: '压缩率', data: ratios, color: '#1769ff', area: true }]" y-name="压缩率（%）" :y-max="ratioYMax" :height="330" />
        <div class="chart-summary-grid">
          <div><span>当前压缩率</span><b>{{ currentRatio }}</b></div>
          <div><span>平均压缩率</span><b>{{ averageRatio }}</b></div>
          <div><span>已处理窗口 / 分块</span><b>{{ trend.length }}</b></div>
          <div><span>当前算法</span><b>{{ data.task.algorithmId.toUpperCase() }}</b></div>
        </div>
      </section>

      <section class="panel recommendation-panel">
        <PanelTitle title="当前推荐策略" icon="✦" />
        <div class="recommendation-table">
          <div v-for="item in data.recommendation.filter(item => !item.label.includes('依据'))" :key="item.label" class="recommend-row">
            <span class="rec-icon">{{ item.icon }}</span>
            <span class="rec-label">{{ item.label }}</span>
            <strong v-html="item.value"></strong>
          </div>
        </div>
      </section>

      <section class="panel task-queue-panel">
        <PanelTitle title="传输任务队列" icon="◷" tone="blue" />
        <div ref="queueContainer" class="strategy-task-table-wrap">
          <table class="strategy-task-table">
            <thead>
              <tr>
                <th>任务</th>
                <th>优先级</th>
                <th>策略</th>
                <th>进度</th>
                <th>打开文件</th>
                <th>打开文件夹</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="task in shownTasks" :key="task.id">
                <td><button class="task-name-button" type="button" @click="openTask(task.id)">{{ task.fileName }}</button></td>
                <td>{{ priorityText(task) }}</td>
                <td><b class="algorithm-code">{{ algorithmText(task) }}</b></td>
                <td>
                  <div class="queue-progress"><i :style="{ width: `${Math.max(0, Math.min(100, task.progressPercent || 0))}%` }"></i></div>
                  <span>{{ Number(task.progressPercent || 0).toFixed(1) }}%</span>
                </td>
                <td>
                  <a v-if="task.packageKind !== 'FOLDER' && task.packageKind !== 'STREAM'" :href="`/api/tasks/${task.id}/content/file`" target="_blank" rel="noopener">打开文件</a>
                  <button v-else class="queue-action-disabled" type="button" disabled aria-disabled="true">打开文件</button>
                </td>
                <td>
                  <a v-if="task.packageKind==='STREAM'" :href="`/api/wheel/replay/recordings/sender/${task.id}.zip`">离线记录</a><RouterLink v-if="task.packageKind==='STREAM'" to="/wheel">实时遥测</RouterLink><a v-else :href="`/api/tasks/${task.id}/browse`" target="_blank" rel="noopener">打开文件夹</a>
                </td>
              </tr>
              <tr v-if="!tasks.length"><td colspan="6" class="queue-empty">暂无传输任务</td></tr>
            </tbody>
          </table>
        </div>
        <div class="table-pagination"><button :disabled="page === 0" @click="page--">上一页</button><span>{{ page + 1 }} / {{ pageCount }}</span><button :disabled="page + 1 >= pageCount" @click="page++">下一页</button></div>
      </section>
    </div>
  </section>
  <div v-else class="empty-panel">正在加载策略分析数据…</div>
</template>
