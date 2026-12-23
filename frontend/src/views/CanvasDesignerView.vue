<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个工程" />
  </div>
  <div v-else class="designer-layout">
    <!-- Left Palette -->
    <el-card shadow="never">
      <template #header><span class="panel-title">图元组件库</span></template>
      <div class="palette-list">
        <el-button
          v-for="item in palette"
          :key="item.type"
          size="small"
          plain
          style="width: 100%; justify-content: flex-start"
          @click="addNode(item)"
        >
          + {{ item.label }}
        </el-button>
      </div>
      <el-divider />
      <div class="palette-tip">点击图元添加到画布，在右侧为其绑定当前工程的点位（共 {{ tags.length }} 个可选）。</div>
    </el-card>

    <!-- Center Canvas -->
    <el-card shadow="never" class="center-canvas">
      <template #header>
        <div class="canvas-head">
          <span class="panel-title">组态画布设计器 (V0.2 预览)</span>
          <el-button size="small" type="primary" @click="saveDraft">保存画布草稿</el-button>
        </div>
      </template>
      <div class="node-board">
        <div
          v-for="node in nodes"
          :key="node.id"
          class="design-node"
          :class="{ selected: selectedNodeId === node.id }"
          @click="selectedNodeId = node.id"
        >
          <div class="design-node-type">{{ node.typeLabel }}</div>
          <div class="design-node-title">{{ node.title }}</div>
          <div class="design-node-tag">{{ node.tagCode || '未绑定 Tag' }}</div>
        </div>
      </div>
    </el-card>

    <!-- Right Inspector -->
    <el-card shadow="never">
      <template #header><span class="panel-title">属性与点位绑定</span></template>
      <el-empty v-if="!selectedNode" description="点击画布中的图元进行配置" :image-size="60" />
      <el-form v-else label-position="top" size="small">
        <el-form-item label="图元标题">
          <el-input v-model="selectedNode.title" />
        </el-form-item>
        <el-form-item label="绑定工程点位 (Tag)">
          <el-select
            v-model="selectedNode.tagId"
            filterable
            placeholder="搜索点位名称或编码"
            style="width: 100%"
            @change="onBindTag"
          >
            <el-option
              v-for="t in tags"
              :key="t.id"
              :label="`${t.tagName} (${t.tagCode})`"
              :value="t.id"
            />
          </el-select>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { platformApi } from '../api/platform';

const props = defineProps<{ projectId: string }>();

interface DesignNode {
  id: string;
  typeLabel: string;
  title: string;
  tagId: string;
  tagCode: string;
}

const palette = [
  { type: 'motor', label: '电机图元' },
  { type: 'vfd', label: '变频器模块' },
  { type: 'breaker', label: '断路器/开关' },
  { type: 'kpi', label: '数值读数卡片' }
];

const tags = ref<any[]>([]);
const nodes = ref<DesignNode[]>([
  { id: 'n-1', typeLabel: '变频器模块', title: '支持变频器', tagId: '', tagCode: '' },
  { id: 'n-2', typeLabel: '电机图元', title: '支持电机', tagId: '', tagCode: '' }
]);
const selectedNodeId = ref('n-1');

const selectedNode = computed(() => nodes.value.find((n) => n.id === selectedNodeId.value) || null);

function addNode(item: { type: string; label: string }) {
  const id = `n-${Date.now()}`;
  nodes.value.push({ id, typeLabel: item.label, title: item.label, tagId: '', tagCode: '' });
  selectedNodeId.value = id;
}

function onBindTag(tagId: string) {
  const t = tags.value.find((item) => item.id === tagId);
  if (selectedNode.value && t) {
    selectedNode.value.tagCode = t.tagCode;
  }
}

function saveDraft() {
  ElMessage.success(`已暂存 ${nodes.value.length} 个画布图元配置（后续将对接后端 View 存储）`);
}

let loadSeq = 0;

async function loadTags() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  for (const n of nodes.value) {
    n.tagId = '';
    n.tagCode = '';
  }
  try {
    const list = await platformApi.listTags(props.projectId);
    if (seq === loadSeq) {
      tags.value = list;
    }
  } catch {
    // ignore load error
  }
}

watch(() => props.projectId, loadTags, { immediate: true });
</script>

<style scoped>
.designer-layout {
  display: grid;
  grid-template-columns: 210px 1fr 270px;
  gap: 12px;
  align-items: start;
}
@media (max-width: 1024px) {
  .designer-layout {
    grid-template-columns: 1fr;
  }
}
.panel-title {
  font-weight: 600;
  font-size: 14px;
}
.palette-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.palette-list :deep(.el-button + .el-button) {
  margin-left: 0;
}
.palette-tip {
  font-size: 12px;
  color: var(--ind-text-muted);
  line-height: 1.5;
}
.canvas-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.node-board {
  min-height: 360px;
  background: var(--ind-surface-sub);
  border: 1px dashed var(--ind-border-strong);
  border-radius: 8px;
  padding: 20px;
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-content: flex-start;
}
.design-node {
  width: 180px;
  padding: 12px;
  border-radius: 8px;
  background: var(--ind-surface);
  border: 1.5px solid var(--ind-border);
  cursor: pointer;
}
.design-node.selected {
  border-color: var(--ind-primary);
  box-shadow: 0 0 0 2px var(--ind-primary-soft);
}
.design-node-type {
  font-size: 11px;
  color: var(--ind-text-muted);
}
.design-node-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ind-text);
  margin-top: 4px;
}
.design-node-tag {
  font-size: 11px;
  font-family: monospace;
  color: var(--ind-primary);
  margin-top: 6px;
}
</style>
