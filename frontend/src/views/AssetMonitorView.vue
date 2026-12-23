<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个工程" />
  </div>
  <div v-else class="monitor-layout" v-loading="loading">
    <!-- Left Asset Topology Tree -->
    <el-card shadow="never" class="asset-tree-card">
      <template #header>
        <div class="panel-header">
          <span>资产拓扑树</span>
          <el-tag size="small" type="info">{{ tags.length }} 点位</el-tag>
        </div>
      </template>
      <el-input
        v-model="assetFilter"
        size="small"
        placeholder="搜索资产节点..."
        clearable
        style="margin-bottom: 10px"
      />
      <el-tree
        ref="treeRef"
        :data="assetTree"
        node-key="id"
        :props="{ label: 'assetName', children: 'children' }"
        :default-expand-all="true"
        :highlight-current="true"
        :filter-node-method="filterAssetNode"
        @node-click="onSelectAsset"
      >
        <template #default="{ data }">
          <div class="tree-node-row">
            <span class="tree-node-label">{{ data.assetName }}</span>
            <span class="tree-node-count">{{ data.totalTagCount }}</span>
          </div>
        </template>
      </el-tree>
    </el-card>

    <!-- Right Dynamic Runtime Workspace -->
    <div class="monitor-main">
      <!-- Asset Header + KPI Summary Strip + Semantic Filter -->
      <el-card shadow="never" class="hero-card">
        <div class="workspace-header">
          <div>
            <div class="workspace-sub">当前资产路径</div>
            <div class="workspace-title">
              <span>{{ selectedAsset?.assetCode || '全部资产' }}</span>
              <span class="ws-badge" :class="connected ? 'ws-on' : 'ws-off'">
                <span class="ws-dot"></span>
                {{ connected ? '实时通道已连接' : '实时通道待机' }}
              </span>
              <QualityLegend />
            </div>
          </div>

          <div class="kpi-strip">
            <div class="kpi-item">
              <span class="kpi-num">{{ scopedTags.length }}</span>
              <span class="kpi-lbl">节点点位</span>
            </div>
            <div class="kpi-item">
              <span class="kpi-num">{{ scopedAnalogCount }}</span>
              <span class="kpi-lbl">模拟量</span>
            </div>
            <div class="kpi-item">
              <span class="kpi-num">{{ scopedBooleanCount }}</span>
              <span class="kpi-lbl">开关量</span>
            </div>
            <div class="kpi-item">
              <span class="kpi-num" :style="{ color: onlineCount > 0 ? 'var(--ind-success)' : 'var(--ind-warning)' }">
                {{ onlineRate }}%
              </span>
              <span class="kpi-lbl">在线正常率</span>
            </div>
          </div>
        </div>

        <div class="filter-row">
          <el-input
            v-model="tagKeyword"
            size="small"
            placeholder="搜索点位名称 / 编码..."
            clearable
            style="width: 200px"
          />
          <div class="semantic-pills">
            <button
              v-for="sem in availableSemantics"
              :key="sem"
              class="sem-pill"
              :class="{ active: selectedSemantic === sem }"
              @click="selectedSemantic = sem"
            >
              {{ sem }}
            </button>
          </div>
        </div>
      </el-card>

      <!-- Analog Micro-Gauge Cards -->
      <div v-if="analogTags.length > 0">
        <div class="section-label">
          <span>关键模拟量 ({{ analogTags.length }})</span>
          <span class="section-hint">点击卡片可切换下方实时趋势曲线 · 悬停查看 Tag 编码</span>
        </div>
        <div class="analog-grid">
          <div
            v-for="tag in visibleAnalogs"
            :key="tag.id"
            class="analog-card"
            :class="[qualityBorderClass(tag.id), { 'is-pinned': pinnedTagIds.includes(tag.id) }]"
            :title="`编码: ${tag.tagCode}${tag.description ? ' | ' + tag.description : ''}`"
            @click="togglePinAnalog(tag.id)"
          >
            <div class="analog-top">
              <span class="analog-name">{{ tag.tagName }}</span>
              <span
                class="quality-badge"
                :class="qualityBadgeClass(tag.id)"
                :title="`${qualityMeta(tag.id).code}: ${qualityMeta(tag.id).desc}`"
              >
                {{ qualityMeta(tag.id).label }}
              </span>
            </div>
            <div class="analog-val-row">
              <span class="analog-val">{{ formatNumeric(tag.id) }}</span>
              <span class="analog-unit">{{ tag.unit || '' }}</span>
            </div>
            <div class="analog-bar-track">
              <div class="analog-bar-fill" :style="{ width: gaugeWidth(tag.id) }"></div>
            </div>
          </div>
        </div>
        <div v-if="analogTags.length > 8" class="expand-row">
          <el-button link type="primary" size="small" @click="showAllAnalogs = !showAllAnalogs">
            {{ showAllAnalogs ? '收起部分模拟量' : `展开全部 ${analogTags.length} 个模拟量` }}
          </el-button>
        </div>
      </div>

      <!-- Trend + Grouped Boolean Status Wall -->
      <el-row :gutter="12">
        <el-col :xs="24" :lg="11" v-if="pinnedSeries.length > 0">
          <TrendChartCard
            :props-config="{ title: '实时与历史趋势', timeRange: '1h', legend: true }"
            :series-bindings="pinnedSeries"
            :tag-values="tagValues"
          />
        </el-col>

        <el-col :xs="24" :lg="pinnedSeries.length > 0 ? 13 : 24">
          <el-card shadow="never" class="status-wall-card">
            <template #header>
              <div class="panel-header">
                <span>状态与开关量指示墙 ({{ booleanTags.length }})</span>
                <el-button
                  v-if="booleanTags.length > 30"
                  link
                  type="primary"
                  size="small"
                  @click="showAllBooleans = !showAllBooleans"
                >
                  {{ showAllBooleans ? '收起' : `查看全部 ${booleanTags.length} 项` }}
                </el-button>
              </div>
            </template>
            <el-empty v-if="booleanTags.length === 0" description="当前筛选下无开关量点位" :image-size="60" />
            <div v-else class="bool-groups">
              <div v-for="grp in groupedBooleans" :key="grp.groupName" class="bool-group-block">
                <div class="bool-group-title">
                  <span>{{ grp.groupName }}</span>
                  <span class="bool-group-count">{{ grp.items.length }}</span>
                </div>
                <div class="bool-grid">
                  <div
                    v-for="tag in grp.items"
                    :key="tag.id"
                    class="bool-item"
                    :title="`${tag.tagCode}${tag.description ? ' | ' + tag.description : ''}`"
                  >
                    <div class="bool-left">
                      <span class="bool-dot" :class="boolDotClass(tag.id)"></span>
                      <span class="bool-name">{{ tag.tagName }}</span>
                    </div>
                    <span class="bool-state">{{ formatBoolState(tag.id) }}</span>
                  </div>
                </div>
              </div>
            </div>
          </el-card>
        </el-col>
      </el-row>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { platformApi } from '../api/platform';
import { useTelemetryWs } from '../composables/useTelemetryWs';
import { buildAssetTree, collectDescendantIds, type AssetTreeNode } from '../utils/assetTree';
import { getQualityMeta } from '../utils/qualityMeta';
import QualityLegend from '../components/QualityLegend.vue';
import TrendChartCard from '../components/widgets/TrendChartCard.vue';

const props = defineProps<{ projectId: string }>();

const loading = ref(false);
const assets = ref<any[]>([]);
const tags = ref<any[]>([]);
const selectedAssetId = ref<string>('');
const assetFilter = ref('');
const tagKeyword = ref('');
const selectedSemantic = ref('全部');
const pinnedTagIds = ref<string[]>([]);
const showAllAnalogs = ref(false);
const showAllBooleans = ref(false);
const treeRef = ref<any>(null);

const { connected, tagValues, connect, disconnect } = useTelemetryWs();

const NUMERIC_TYPES = new Set(['INT16', 'INT32', 'INT64', 'FLOAT32', 'FLOAT64']);

function parseSemantics(raw: string | undefined): string[] {
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.map(String) : [];
  } catch {
    return [];
  }
}

const assetTree = computed<AssetTreeNode[]>(() => buildAssetTree(assets.value, tags.value, true));

const selectedAsset = computed(() => assets.value.find((a) => a.id === selectedAssetId.value) || null);

const descendantIds = computed<Set<string>>(() => collectDescendantIds(assetTree.value, selectedAssetId.value));

const scopedTags = computed(() => {
  if (!selectedAssetId.value) return tags.value;
  return tags.value.filter((t) => descendantIds.value.has(t.assetId));
});

const scopedAnalogCount = computed(() => scopedTags.value.filter((t) => NUMERIC_TYPES.has(t.valueType)).length);
const scopedBooleanCount = computed(() => scopedTags.value.length - scopedAnalogCount.value);
const onlineCount = computed(
  () => scopedTags.value.filter((t) => tagValues[t.id]?.quality === 'GOOD').length
);
const onlineRate = computed(() =>
  scopedTags.value.length === 0 ? 0 : Math.round((onlineCount.value / scopedTags.value.length) * 100)
);

const availableSemantics = computed(() => {
  const set = new Set<string>(['全部']);
  for (const t of scopedTags.value) {
    for (const s of parseSemantics(t.semanticTagsJson)) {
      set.add(s);
    }
  }
  return Array.from(set);
});

const filteredTags = computed(() => {
  const kw = tagKeyword.value.trim().toLowerCase();
  return scopedTags.value.filter((t) => {
    if (selectedSemantic.value !== '全部') {
      const sems = parseSemantics(t.semanticTagsJson);
      if (!sems.includes(selectedSemantic.value)) return false;
    }
    if (kw) {
      const name = (t.tagName || '').toLowerCase();
      const code = (t.tagCode || '').toLowerCase();
      if (!name.includes(kw) && !code.includes(kw)) return false;
    }
    return true;
  });
});

const analogTags = computed(() => filteredTags.value.filter((t) => NUMERIC_TYPES.has(t.valueType)));
const booleanTags = computed(() => filteredTags.value.filter((t) => !NUMERIC_TYPES.has(t.valueType)));

const visibleAnalogs = computed(() => (showAllAnalogs.value ? analogTags.value : analogTags.value.slice(0, 8)));
const visibleBooleans = computed(() => (showAllBooleans.value ? booleanTags.value : booleanTags.value.slice(0, 30)));

const groupedBooleans = computed(() => {
  const groups = new Map<string, any[]>();
  for (const t of visibleBooleans.value) {
    const sems = parseSemantics(t.semanticTagsJson);
    const key = sems[0] || '通用状态';
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(t);
  }
  return Array.from(groups.entries()).map(([groupName, items]) => ({ groupName, items }));
});

const pinnedSeries = computed(() => {
  const activeIds = pinnedTagIds.value.filter((id) => analogTags.value.some((t) => t.id === id));
  const ids = activeIds.length > 0 ? activeIds : analogTags.value.slice(0, 2).map((t) => t.id);
  return ids.map((id) => {
    const tag = tags.value.find((t) => t.id === id);
    return { tagId: id, name: tag?.tagName || id };
  });
});

function filterAssetNode(value: string, data: AssetTreeNode) {
  if (!value) return true;
  return data.assetName.toLowerCase().includes(value.toLowerCase());
}

watch(assetFilter, (val) => {
  treeRef.value?.filter(val);
});

function onSelectAsset(node: AssetTreeNode) {
  selectedAssetId.value = node.id;
  selectedSemantic.value = '全部';
  showAllAnalogs.value = false;
  showAllBooleans.value = false;
}

function togglePinAnalog(tagId: string) {
  const idx = pinnedTagIds.value.indexOf(tagId);
  if (idx >= 0) {
    pinnedTagIds.value.splice(idx, 1);
  } else {
    if (pinnedTagIds.value.length >= 4) pinnedTagIds.value.shift();
    pinnedTagIds.value.push(tagId);
  }
}

function qualityMeta(tagId: string) {
  return getQualityMeta(tagValues[tagId]?.quality);
}

function qualityBorderClass(tagId: string) {
  return qualityMeta(tagId).borderClass;
}

function qualityBadgeClass(tagId: string) {
  return qualityMeta(tagId).badgeClass;
}

function gaugeWidth(tagId: string) {
  const live = tagValues[tagId];
  if (!live || live.quality !== 'GOOD' || typeof live.value !== 'number') return '0%';
  const pct = Math.max(4, Math.min(100, Math.abs(live.value)));
  return `${pct}%`;
}

function formatNumeric(tagId: string) {
  const live = tagValues[tagId];
  if (!live || live.value === null || live.value === undefined) return '--';
  if (typeof live.value === 'number') return Number.isInteger(live.value) ? String(live.value) : live.value.toFixed(2);
  return String(live.value);
}

function boolDotClass(tagId: string) {
  const live = tagValues[tagId];
  if (!live || live.quality !== 'GOOD') return 'dot-stale';
  return live.value === true || live.value === 1 || live.value === 'true' ? 'dot-on' : 'dot-off';
}

function formatBoolState(tagId: string) {
  const live = tagValues[tagId];
  if (!live || live.quality !== 'GOOD') return getQualityMeta(live?.quality).label;
  return live.value === true || live.value === 1 || live.value === 'true' || live.value === '1'
    ? '1 · 运行'
    : '0 · 待机';
}

let loadSeq = 0;

async function loadData() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  loading.value = true;
  try {
    const [aList, tList] = await Promise.all([
      platformApi.listAssets(props.projectId),
      platformApi.listTags(props.projectId)
    ]);
    if (seq !== loadSeq) return;
    assets.value = aList;
    tags.value = tList;
    const firstWithTags =
      aList.find((a) => a.parentId && tList.some((t) => t.assetId === a.id)) || aList[0] || null;
    selectedAssetId.value = firstWithTags ? firstWithTags.id : '';
  } catch {
    // ignore load error
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

watch(
  () => [props.projectId, scopedTags.value.slice(0, 200).map((t) => t.id).join(',')],
  () => {
    if (props.projectId && scopedTags.value.length > 0) {
      connect(
        props.projectId,
        scopedTags.value.slice(0, 200).map((t) => t.id)
      );
    } else {
      disconnect();
    }
  }
);

watch(
  () => props.projectId,
  () => {
    pinnedTagIds.value = [];
    loadData();
  },
  { immediate: true }
);
</script>

<style scoped>
.monitor-layout {
  display: grid;
  grid-template-columns: 260px 1fr;
  gap: 14px;
  align-items: start;
}
@media (max-width: 960px) {
  .monitor-layout {
    grid-template-columns: 1fr;
  }
}
.asset-tree-card {
  position: sticky;
  top: 70px;
}
.panel-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-weight: 600;
  font-size: 14px;
  color: var(--ind-text);
}
.tree-node-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
  padding-right: 6px;
  font-size: 13px;
}
.tree-node-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tree-node-count {
  font-size: 11px;
  color: var(--ind-text-muted);
  font-variant-numeric: tabular-nums;
}
.monitor-main {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.hero-card {
  border-top: 2px solid var(--ind-primary);
}
.workspace-header {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.workspace-sub {
  font-size: 11px;
  text-transform: uppercase;
  letter-spacing: 0.4px;
  color: var(--ind-text-muted);
}
.workspace-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 18px;
  font-weight: 700;
  margin-top: 2px;
  color: var(--ind-text);
}
.ws-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 500;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid var(--ind-border);
  background: var(--ind-surface-sub);
}
.ws-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}
.ws-on .ws-dot {
  background: var(--ind-success);
  box-shadow: 0 0 6px var(--ind-success);
}
.ws-off .ws-dot {
  background: var(--ind-warning);
}
.kpi-strip {
  display: flex;
  gap: 18px;
  padding: 6px 14px;
  border-radius: 8px;
  background: var(--ind-surface-sub);
  border: 1px solid var(--ind-border);
}
.kpi-item {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}
.kpi-num {
  font-size: 18px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  line-height: 1.1;
  color: var(--ind-text);
}
.kpi-lbl {
  font-size: 11px;
  color: var(--ind-text-muted);
  margin-top: 2px;
}
.filter-row {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--ind-border);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.semantic-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.sem-pill {
  border: 1px solid var(--ind-border);
  background: var(--ind-surface-sub);
  color: var(--ind-text-sub);
  font-size: 12px;
  padding: 4px 10px;
  border-radius: 999px;
  cursor: pointer;
  transition: all 0.15s;
}
.sem-pill:hover {
  border-color: var(--ind-primary);
  color: var(--ind-primary);
}
.sem-pill.active {
  background: var(--ind-primary);
  border-color: var(--ind-primary);
  color: #ffffff;
  font-weight: 600;
}
.section-label {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  font-weight: 600;
  color: var(--ind-text);
  margin-bottom: 8px;
}
.section-hint {
  font-size: 12px;
  font-weight: 400;
  color: var(--ind-text-muted);
}
.analog-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 10px;
}
.analog-card {
  background: var(--ind-surface);
  border: 1px solid var(--ind-border);
  border-left-width: 3px;
  border-radius: 10px;
  padding: 12px 14px;
  cursor: pointer;
  transition: all 0.15s;
}
.analog-card:hover {
  border-color: var(--ind-primary);
  transform: translateY(-1px);
}
.analog-card.is-pinned {
  box-shadow: 0 0 0 1px var(--ind-primary);
  border-color: var(--ind-primary);
}
.q-border-good {
  border-left-color: var(--ind-success);
}
.q-border-bad {
  border-left-color: var(--ind-danger);
}
.q-border-stale {
  border-left-color: var(--ind-warning);
}
.analog-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
}
.analog-name {
  font-size: 13px;
  font-weight: 500;
  color: var(--ind-text-sub);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.quality-badge {
  font-size: 10px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  flex-shrink: 0;
}
.qb-good {
  background: rgba(16, 185, 129, 0.14);
  color: var(--ind-success);
}
.qb-bad {
  background: rgba(239, 68, 68, 0.14);
  color: var(--ind-danger);
}
.qb-stale {
  background: rgba(245, 158, 11, 0.14);
  color: var(--ind-warning);
}
.qb-disabled {
  background: rgba(148, 163, 184, 0.16);
  color: var(--ind-stale);
}
.analog-val-row {
  margin-top: 8px;
  display: flex;
  align-items: baseline;
  gap: 5px;
}
.analog-val {
  font-size: 26px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--ind-text);
  line-height: 1.1;
}
.analog-unit {
  font-size: 12px;
  color: var(--ind-text-muted);
}
.analog-bar-track {
  margin-top: 10px;
  height: 3px;
  border-radius: 2px;
  background: var(--ind-surface-sub);
  overflow: hidden;
}
.analog-bar-fill {
  height: 100%;
  background: var(--ind-primary);
  transition: width 0.25s ease;
}
.expand-row {
  margin-top: 6px;
  text-align: right;
}
.status-wall-card {
  height: 100%;
}
.bool-groups {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.bool-group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--ind-text-sub);
  margin-bottom: 6px;
}
.bool-group-count {
  font-size: 11px;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--ind-surface-sub);
  border: 1px solid var(--ind-border);
  color: var(--ind-text-muted);
}
.bool-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 8px;
}
.bool-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 7px 10px;
  border: 1px solid var(--ind-border);
  border-radius: 7px;
  background: var(--ind-surface-sub);
  font-size: 12px;
}
.bool-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.bool-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  flex-shrink: 0;
}
.dot-on {
  background: var(--ind-success);
  box-shadow: 0 0 6px var(--ind-success);
}
.dot-off {
  background: var(--ind-stale);
}
.dot-stale {
  background: var(--ind-warning);
}
.bool-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ind-text);
}
.bool-state {
  font-family: monospace;
  font-size: 11px;
  color: var(--ind-text-muted);
  flex-shrink: 0;
  margin-left: 8px;
}
</style>
