<template>
  <el-card shadow="hover" class="widget-card">
    <template #header>
      <div class="card-header">
        <span>{{ propsConfig.title || '历史趋势' }}</span>
        <el-tag size="small" type="info">{{ propsConfig.timeRange || '1h' }}</el-tag>
      </div>
    </template>
    <div ref="chartEl" class="chart-box"></div>
  </el-card>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as echarts from 'echarts';
import type { TagLiveValue } from '../../types/runtime';

const props = defineProps<{
  propsConfig: Record<string, any>;
  seriesBindings: Array<{ tagId: string; name?: string }>;
  tagValues: Record<string, TagLiveValue>;
}>();

const chartEl = ref<HTMLElement | null>(null);
let chart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;
const seriesData = new Map<string, Array<[string, number]>>();

async function loadHistory() {
  for (const s of props.seriesBindings || []) {
    try {
      const resp = await fetch(`/api/v1/tags/${s.tagId}/history?limit=200`);
      if (resp.ok) {
        const rows = await resp.json();
        seriesData.set(
          s.tagId,
          rows
            .filter((r: any) => r.numericValue !== null && r.numericValue !== undefined)
            .map((r: any) => [r.timestamp, r.numericValue] as [string, number])
        );
      }
    } catch {
      // ignore offline preview
    }
  }
  renderChart();
}

function renderChart() {
  if (!chart) return;
  const styles = getComputedStyle(document.documentElement);
  const textColor = styles.getPropertyValue('--ind-text-sub').trim() || '#606266';
  const splitColor = styles.getPropertyValue('--ind-border').trim() || '#e4e7ed';
  chart.setOption(
    {
      tooltip: { trigger: 'axis' },
      legend: { show: props.propsConfig.legend !== false, textStyle: { color: textColor } },
      grid: { left: 44, right: 16, top: 30, bottom: 28 },
      xAxis: { type: 'time', axisLabel: { color: textColor }, axisLine: { lineStyle: { color: splitColor } } },
      yAxis: { type: 'value', scale: true, axisLabel: { color: textColor }, splitLine: { lineStyle: { color: splitColor } } },
      series: (props.seriesBindings || []).map((s) => ({
        name: s.name || s.tagId,
        type: 'line',
        showSymbol: false,
        data: seriesData.get(s.tagId) || []
      }))
    },
    true
  );
}

watch(
  () => props.tagValues,
  (map) => {
    let changed = false;
    for (const s of props.seriesBindings || []) {
      const live = map[s.tagId];
      if (live && live.quality === 'GOOD' && typeof live.value === 'number') {
        const arr = seriesData.get(s.tagId) || [];
        const lastTs = arr.length > 0 ? arr[arr.length - 1][0] : '';
        if (lastTs !== live.receivedTimestamp) {
          arr.push([live.receivedTimestamp, live.value]);
          if (arr.length > 300) arr.shift();
          seriesData.set(s.tagId, arr);
          changed = true;
        }
      }
    }
    if (changed) renderChart();
  },
  { deep: true }
);

watch(
  () => (props.seriesBindings || []).map((s) => s.tagId).join(','),
  () => {
    seriesData.clear();
    if (chart) {
      loadHistory();
    }
  }
);

onMounted(() => {
  if (chartEl.value) {
    chart = echarts.init(chartEl.value);
    loadHistory();
    if (typeof ResizeObserver !== 'undefined') {
      resizeObserver = new ResizeObserver(() => chart?.resize());
      resizeObserver.observe(chartEl.value);
    }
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
.widget-card { height: 100%; }
.card-header { display: flex; justify-content: space-between; align-items: center; font-weight: 600; }
.chart-box { width: 100%; height: 220px; }
</style>
