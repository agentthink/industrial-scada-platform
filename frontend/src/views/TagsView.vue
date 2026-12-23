<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个项目" />
  </div>
  <el-row v-else :gutter="16">
    <el-col :span="6">
      <el-card shadow="never">
        <template #header>
          <div style="display: flex; justify-content: space-between; align-items: center">
            <span>资产组织树 (Asset)</span>
            <el-button size="small" link @click="selectedAssetId = ''">全部</el-button>
          </div>
        </template>
        <el-tree
          :data="assetTree"
          :props="{ label: 'assetName', children: 'children' }"
          node-key="id"
          default-expand-all
          highlight-current
          @node-click="(n: any) => (selectedAssetId = n.id)"
        >
          <template #default="{ data }">
            <div style="display: flex; justify-content: space-between; align-items: center; width: 100%; padding-right: 6px; font-size: 13px">
              <span style="overflow: hidden; text-overflow: ellipsis; white-space: nowrap">{{ data.assetName }}</span>
              <span style="font-size: 11px; color: var(--ind-text-muted); font-variant-numeric: tabular-nums">{{ data.totalTagCount }}</span>
            </div>
          </template>
        </el-tree>
      </el-card>
    </el-col>

    <el-col :span="18">
      <el-card shadow="never">
        <template #header>
          <div class="toolbar">
            <span>实时点表浏览器 (Tag & Binding)</span>
            <div style="display: flex; gap: 8px; align-items: center">
              <QualityLegend />
              <el-input v-model="keyword" size="small" placeholder="搜索编码/名称/地址" style="width: 180px" clearable />
              <el-button size="small" @click="downloadTemplate">下载标准模板</el-button>
              <el-upload
                :show-file-list="false"
                :http-request="handleImport"
                accept=".xlsx,.xls,.csv"
              >
                <el-button size="small" type="primary">Excel 批量导入</el-button>
              </el-upload>
            </div>
          </div>
        </template>

        <el-table :data="pagedTags" size="small" max-height="520" empty-text="暂无点位，可点击右上角下载标准模板并导入">
          <el-table-column prop="tagCode" label="Tag 编码" width="160" />
          <el-table-column prop="tagName" label="名称" width="140" />
          <el-table-column prop="address" label="物理地址" width="120" />
          <el-table-column prop="valueType" label="类型" width="90" />
          <el-table-column label="当前工程值" width="130">
            <template #default="{ row }">
              <strong>{{ formatVal(row.id) }}</strong> {{ row.unit || '' }}
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="rowQuality(row).elType"
                :title="`${rowQuality(row).code}: ${rowQuality(row).desc}`"
              >
                {{ rowQuality(row).label }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="semanticTagsJson" label="语义标签" show-overflow-tooltip />
        </el-table>

        <div class="pagination-bar">
          <el-pagination
            v-model:current-page="currentPage"
            v-model:page-size="pageSize"
            :page-sizes="[20, 50, 100]"
            :total="filteredTags.length"
            layout="total, sizes, prev, pager, next"
            size="small"
          />
        </div>
      </el-card>
    </el-col>
  </el-row>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { platformApi } from '../api/platform';
import { useTelemetryWs } from '../composables/useTelemetryWs';
import { buildAssetTree, collectDescendantIds } from '../utils/assetTree';
import { getQualityMeta } from '../utils/qualityMeta';
import QualityLegend from '../components/QualityLegend.vue';

const props = defineProps<{ projectId: string }>();
const { tagValues, connect } = useTelemetryWs();

const assets = ref<any[]>([]);
const tags = ref<any[]>([]);
const bindings = ref<any[]>([]);
const selectedAssetId = ref('');
const keyword = ref('');
const currentPage = ref(1);
const pageSize = ref(50);

const assetTree = computed(() => buildAssetTree(assets.value, tags.value, true));

const descendantIds = computed(() => collectDescendantIds(assetTree.value, selectedAssetId.value));

const mergedTags = computed(() => {
  const bindByTag = new Map<string, any>();
  for (const b of bindings.value) {
    if (b.enabled || !bindByTag.has(b.tagId)) {
      bindByTag.set(b.tagId, b);
    }
  }
  return tags.value.map((t) => ({
    ...t,
    address: bindByTag.get(t.id)?.address || '--'
  }));
});

function rowQuality(row: any) {
  if (row.enabled === false) return getQualityMeta('DISABLED');
  return getQualityMeta(tagValues[row.id]?.quality);
}

const filteredTags = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return mergedTags.value.filter((t) => {
    if (selectedAssetId.value && !descendantIds.value.has(t.assetId)) return false;
    if (!kw) return true;
    return (
      (t.tagCode || '').toLowerCase().includes(kw) ||
      (t.tagName || '').toLowerCase().includes(kw) ||
      (t.address && t.address.toLowerCase().includes(kw))
    );
  });
});

const pagedTags = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value;
  return filteredTags.value.slice(start, start + pageSize.value);
});

function formatVal(tagId: string) {
  const v = tagValues[tagId]?.value;
  return v === undefined || v === null ? '--' : String(v);
}

function downloadTemplate() {
  window.open(`/api/v1/projects/${props.projectId}/tags/import/template`, '_blank');
}

async function handleImport(opt: { file: File }) {
  try {
    const dry = await platformApi.importTags(props.projectId, opt.file, true);
    if (dry.errors.length > 0) {
      ElMessage.error(`校验失败（共 ${dry.errors.length} 处）：${dry.errors[0]}`);
      return;
    }
    const res = await platformApi.importTags(props.projectId, opt.file, false);
    ElMessage.success(`成功导入 ${res.importedCount} 条点位，请前往设备页面发布配置`);
    await loadAll();
  } catch (e: any) {
    ElMessage.error(e.message);
  }
}

let loadSeq = 0;

async function loadAll() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  try {
    const [aList, tList, bList] = await Promise.all([
      platformApi.listAssets(props.projectId),
      platformApi.listTags(props.projectId),
      platformApi.listBindings(props.projectId)
    ]);
    if (seq !== loadSeq) return;
    assets.value = aList;
    tags.value = tList;
    bindings.value = bList;
  } catch (e: any) {
    if (seq === loadSeq) {
      ElMessage.error(e?.message || '加载点表失败');
    }
  }
}

watch([selectedAssetId, keyword], () => {
  currentPage.value = 1;
});

watch(
  () => [props.projectId, pagedTags.value.map((t) => t.id).join(',')],
  () => {
    const ids = pagedTags.value.map((t) => t.id);
    if (props.projectId && ids.length > 0) {
      connect(props.projectId, ids);
    }
  }
);

watch(() => props.projectId, loadAll, { immediate: true });
</script>

<style scoped>
.toolbar { display: flex; justify-content: space-between; align-items: center; }
.pagination-bar { margin-top: 12px; display: flex; justify-content: flex-end; }
</style>
