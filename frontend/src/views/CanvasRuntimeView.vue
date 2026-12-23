<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个工程" />
  </div>
  <div v-else class="canvas-page">
    <el-card shadow="never">
      <div class="canvas-toolbar">
        <div class="canvas-tabs">
          <el-radio-group v-model="activeScene" size="small">
            <el-radio-button value="control-chain">控制链流程图 (Flow)</el-radio-button>
            <el-radio-button value="power-sld">一次接线示意图 (SLD)</el-radio-button>
          </el-radio-group>
          <el-tag size="small" type="info">已自动匹配当前工程点位</el-tag>
        </div>
        <el-button size="small" type="primary" plain @click="$emit('open-designer')">
          在组态设计器中编辑
        </el-button>
      </div>
    </el-card>

    <el-card shadow="never" class="canvas-stage-card">
      <div v-if="activeScene === 'control-chain'" class="canvas-stage">
        <svg viewBox="0 0 880 280" class="scada-svg">
          <defs>
            <marker id="arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
              <path d="M 0 1 L 10 5 L 0 9 z" fill="#409eff" />
            </marker>
          </defs>
          <!-- Animated flow edges -->
          <path d="M 180 135 L 250 135" stroke="#409eff" stroke-width="2.5" class="flow-line" marker-end="url(#arrow)" fill="none" />
          <path d="M 390 135 L 470 135" stroke="#409eff" stroke-width="2.5" class="flow-line" marker-end="url(#arrow)" fill="none" />
          <path d="M 610 135 L 690 135" stroke="#67c23a" stroke-width="2.5" class="flow-line" marker-end="url(#arrow)" fill="none" />

          <g transform="translate(30,95)">
            <rect width="150" height="80" rx="8" fill="#ffffff" stroke="#dcdfe6" stroke-width="1.5" />
            <text x="75" y="30" text-anchor="middle" fill="#303133" font-size="13" font-weight="600">主令 / 操作站</text>
            <text x="75" y="54" text-anchor="middle" fill="#67c23a" font-size="12" font-family="monospace">
              {{ readDisplay(matchedTags.cmd, '指令') }}
            </text>
          </g>

          <g transform="translate(250,95)">
            <rect width="140" height="80" rx="8" fill="#ffffff" stroke="#dcdfe6" stroke-width="1.5" />
            <text x="70" y="30" text-anchor="middle" fill="#303133" font-size="13" font-weight="600">PLC 控制逻辑</text>
            <text x="70" y="54" text-anchor="middle" fill="#409eff" font-size="12" font-family="monospace">
              {{ matchedTags.cmd?.tagCode || '未绑定Tag' }}
            </text>
          </g>

          <g transform="translate(470,95)">
            <rect width="140" height="80" rx="8" fill="#ffffff" stroke="#409eff" stroke-width="2" />
            <text x="70" y="30" text-anchor="middle" fill="#303133" font-size="13" font-weight="600">变频驱动器</text>
            <text x="70" y="54" text-anchor="middle" fill="#67c23a" font-size="12" font-family="monospace">
              {{ readDisplay(matchedTags.current, '电流') }}
            </text>
          </g>

          <g transform="translate(690,95)">
            <rect width="150" height="80" rx="8" fill="#ffffff" stroke="#dcdfe6" stroke-width="1.5" />
            <text x="75" y="30" text-anchor="middle" fill="#303133" font-size="13" font-weight="600">执行电机</text>
            <text x="75" y="54" text-anchor="middle" fill="#67c23a" font-size="12" font-family="monospace">
              {{ readDisplay(matchedTags.feedback, '反馈') }}
            </text>
          </g>
        </svg>
      </div>

      <div v-else class="canvas-stage">
        <svg viewBox="0 0 880 300" class="scada-svg">
          <line x1="80" y1="60" x2="800" y2="60" stroke="#909399" stroke-width="4" />
          <text x="80" y="42" fill="#303133" font-size="12" font-weight="600">10kV / 440V 主母线</text>

          <g v-for="(br, i) in [180, 420, 660]" :key="i">
            <line :x1="br" y1="60" :x2="br" y2="120" stroke="#909399" stroke-width="2" />
            <rect :x="br - 12" y="120" width="24" height="32" rx="3" fill="#f56c6c" stroke="#c45656" />
            <line :x1="br" y1="152" :x2="br" y2="200" stroke="#909399" stroke-width="2" />
            <rect :x="br - 60" y="200" width="120" height="54" rx="6" fill="#ffffff" stroke="#dcdfe6" stroke-width="1.5" />
            <text :x="br" y="224" text-anchor="middle" fill="#303133" font-size="12" font-weight="600">
              {{ ['主馈线柜', '变频整流柜', '辅助电源柜'][i] }}
            </text>
            <text :x="br" y="242" text-anchor="middle" fill="#909399" font-size="11">闭合运行</text>
          </g>
        </svg>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { platformApi } from '../api/platform';
import { useTelemetryWs } from '../composables/useTelemetryWs';

const props = defineProps<{ projectId: string }>();
defineEmits<{ (e: 'open-designer'): void }>();

const activeScene = ref<'control-chain' | 'power-sld'>('control-chain');
const tags = ref<any[]>([]);
const { tagValues, connect } = useTelemetryWs();

const matchedTags = computed(() => {
  const findFirst = (kw: string) => tags.value.find((t) => (t.tagName || '').includes(kw));
  return {
    cmd: findFirst('速度指令') || tags.value[0] || null,
    feedback: findFirst('速度反馈') || tags.value[1] || null,
    current: findFirst('电流') || tags.value[2] || null
  };
});

function readDisplay(tag: any, fallbackLabel: string) {
  if (!tag) return `${fallbackLabel}: --`;
  const live = tagValues[tag.id];
  const val = live && live.value !== undefined && live.value !== null ? live.value : '--';
  return `${val} ${tag.unit || ''}`.trim();
}

let loadSeq = 0;

async function loadTags() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  try {
    const list = await platformApi.listTags(props.projectId);
    if (seq !== loadSeq) return;
    tags.value = list;
    const ids = [matchedTags.value.cmd?.id, matchedTags.value.feedback?.id, matchedTags.value.current?.id].filter(Boolean);
    if (ids.length > 0) {
      connect(props.projectId, ids);
    }
  } catch {
    // ignore load error
  }
}

watch(() => props.projectId, loadTags, { immediate: true });
</script>

<style scoped>
.canvas-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.canvas-toolbar {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
.canvas-tabs {
  display: flex;
  align-items: center;
  gap: 12px;
}
.canvas-stage {
  background: var(--ind-surface-sub);
  border: 1px dashed var(--ind-border-strong);
  border-radius: 8px;
  padding: 16px;
}
.scada-svg {
  width: 100%;
  height: 300px;
}
@keyframes flowDash {
  to {
    stroke-dashoffset: -24;
  }
}
.flow-line {
  stroke-dasharray: 6 6;
  animation: flowDash 1.2s linear infinite;
}
</style>
