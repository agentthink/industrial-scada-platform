<template>
  <div class="ai-chart-wrap">
    <div class="ai-chart-title">
      <span>趋势曲线预览</span>
      <span class="ai-chart-count">{{ series.length }} 条序列</span>
    </div>
    <div ref="chartEl" class="ai-chart-canvas"></div>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as echarts from 'echarts';
import type { AiChartSeries } from '../api/platform';

const props = defineProps<{
  series: AiChartSeries[];
  isDark?: boolean;
}>();

const chartEl = ref<HTMLElement | null>(null);
let chart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;

function renderChart() {
  if (!chartEl.value) return;
  if (!chart) {
    chart = echarts.init(chartEl.value);
  }
  const styles = getComputedStyle(document.documentElement);
  const textColor = styles.getPropertyValue('--ind-text-sub').trim() || (props.isDark ? '#cbd5e1' : '#475569');
  const splitColor = styles.getPropertyValue('--ind-border').trim() || (props.isDark ? '#334155' : '#e2e8f0');

  chart.setOption(
    {
      tooltip: { trigger: 'axis' },
      legend: {
        type: 'scroll',
        top: 0,
        textStyle: { color: textColor, fontSize: 11 }
      },
      grid: { left: 46, right: 16, top: 34, bottom: 24 },
      xAxis: {
        type: 'time',
        axisLabel: { color: textColor, fontSize: 10 },
        axisLine: { lineStyle: { color: splitColor } }
      },
      yAxis: {
        type: 'value',
        scale: true,
        axisLabel: { color: textColor, fontSize: 10 },
        splitLine: { lineStyle: { color: splitColor } }
      },
      series: props.series.map((s) => ({
        name: s.unit ? `${s.tagName} (${s.unit})` : s.tagName,
        type: 'line',
        smooth: true,
        showSymbol: s.points.length <= 20,
        data: s.points.map((p) => [p.ts, p.value])
      }))
    },
    true
  );
  chart.resize();
}

watch(
  () => [props.series, props.isDark],
  async () => {
    await nextTick();
    renderChart();
  },
  { deep: true }
);

onMounted(async () => {
  await nextTick();
  renderChart();
  if (chartEl.value && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => chart?.resize());
    resizeObserver.observe(chartEl.value);
  }
});

onBeforeUnmount(() => {
  resizeObserver?.disconnect();
  resizeObserver = null;
  chart?.dispose();
  chart = null;
});
</script>

<style scoped>
.ai-chart-wrap {
  margin-top: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  border: 1px solid var(--ind-border, #e2e8f0);
  background: var(--ind-bg, rgba(15, 23, 42, 0.03));
}

.ai-chart-title {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  font-weight: 600;
  color: var(--ind-text-main, #1e293b);
  margin-bottom: 6px;
}

.ai-chart-count {
  font-size: 11px;
  font-weight: 400;
  color: var(--ind-text-sub, #64748b);
}

.ai-chart-canvas {
  width: 100%;
  height: 210px;
}
</style>
