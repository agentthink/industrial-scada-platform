<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个工程" />
  </div>
  <div v-else class="trends-layout">
    <el-card shadow="never" class="tag-picker-card">
      <template #header>
        <div class="panel-header">
          <span>点位选择 (最多 8 条)</span>
          <el-button link type="primary" size="small" @click="selectedIds = []">清空</el-button>
        </div>
      </template>
      <div class="picker-filters">
        <el-input v-model="keyword" size="small" placeholder="搜索点位名称/编码" clearable />
        <el-select v-model="selectedAssetId" size="small" placeholder="按资产筛选" clearable style="width: 100%">
          <el-option v-for="a in activeAssets" :key="a.id" :label="a.assetCode" :value="a.id" />
        </el-select>
      </div>
      <el-scrollbar height="460px" style="margin-top: 10px">
        <el-checkbox-group v-model="selectedIds" :max="8" class="tag-checkbox-list">
          <el-checkbox v-for="t in filteredTags" :key="t.id" :value="t.id" class="tag-check-item">
            <span class="check-name">{{ t.tagName }}</span>
            <span class="check-type">{{ t.valueType }}{{ t.unit ? ` (${t.unit})` : '' }}</span>
          </el-checkbox>
        </el-checkbox-group>
      </el-scrollbar>
    </el-card>

    <div class="trends-chart-wrap">
      <el-empty v-if="seriesBindings.length === 0" description="请在左侧勾选需要对比的点位" />
      <TrendChartCard
        v-else
        :props-config="{ title: '多点位实时与历史趋势对比', timeRange: '1h', legend: true }"
        :series-bindings="seriesBindings"
        :tag-values="tagValues"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { platformApi } from '../api/platform';
import { useTelemetryWs } from '../composables/useTelemetryWs';
import TrendChartCard from '../components/widgets/TrendChartCard.vue';

const props = defineProps<{ projectId: string }>();

const assets = ref<any[]>([]);
const tags = ref<any[]>([]);
const keyword = ref('');
const selectedAssetId = ref('');
const selectedIds = ref<string[]>([]);

const { tagValues, connect } = useTelemetryWs();

const activeAssets = computed(() => {
  const used = new Set(tags.value.map((t) => t.assetId).filter(Boolean));
  return assets.value.filter((a) => used.has(a.id));
});

const filteredTags = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return tags.value.filter((t) => {
    if (selectedAssetId.value && t.assetId !== selectedAssetId.value) return false;
    if (kw && !(t.tagName || '').toLowerCase().includes(kw) && !(t.tagCode || '').toLowerCase().includes(kw)) {
      return false;
    }
    return true;
  });
});

const seriesBindings = computed(() =>
  selectedIds.value.map((id) => {
    const t = tags.value.find((item) => item.id === id);
    return { tagId: id, name: t ? `${t.tagName}${t.unit ? ` (${t.unit})` : ''}` : id };
  })
);

let loadSeq = 0;

async function loadData() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  try {
    const [aList, tList] = await Promise.all([
      platformApi.listAssets(props.projectId),
      platformApi.listTags(props.projectId)
    ]);
    if (seq !== loadSeq) return;
    assets.value = aList;
    tags.value = tList;
    const numericDefaults = tList
      .filter((t) => ['INT16', 'INT32', 'FLOAT32', 'FLOAT64'].includes(t.valueType))
      .slice(0, 2)
      .map((t) => t.id);
    selectedIds.value = numericDefaults;
  } catch {
    // ignore load failure
  }
}

watch(
  () => [props.projectId, selectedIds.value.join(',')],
  () => {
    if (props.projectId && selectedIds.value.length > 0) {
      connect(props.projectId, selectedIds.value);
    }
  }
);

watch(() => props.projectId, loadData, { immediate: true });
</script>

<style scoped>
.trends-layout {
  display: grid;
  grid-template-columns: 300px 1fr;
  gap: 14px;
  align-items: start;
}
@media (max-width: 960px) {
  .trends-layout {
    grid-template-columns: 1fr;
  }
}
.panel-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-weight: 600;
  font-size: 14px;
}
.picker-filters {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.tag-checkbox-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.tag-check-item {
  margin-right: 0;
  width: 100%;
}
.check-name {
  font-size: 12px;
  color: var(--ind-text);
}
.check-type {
  font-size: 11px;
  color: var(--ind-text-muted);
  margin-left: 6px;
}
.trends-chart-wrap {
  min-height: 360px;
}
</style>
