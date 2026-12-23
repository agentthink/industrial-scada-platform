<template>
  <el-drawer
    :model-value="modelValue"
    @update:model-value="emit('update:modelValue', $event)"
    size="540px"
    :with-header="false"
    append-to-body
    class="ai-drawer"
  >
    <div class="ai-panel" :class="{ dark: isDark }">
      <!-- Header -->
      <div class="ai-header">
        <div class="ai-title-row">
          <div class="ai-title-group">
            <span class="ai-spark">✦</span>
            <span class="ai-title">AI 智能问数助手</span>
            <el-tag size="small" :type="status?.mode === 'LLM' ? 'success' : 'warning'" effect="plain">
              {{ status?.mode === 'LLM' ? `大模型在线 · ${status.model}` : '本地只读检索降级' }}
            </el-tag>
          </div>
          <div class="ai-actions">
            <el-button size="small" text @click="clearMessages" :disabled="loading || messages.length === 0">清空</el-button>
            <el-button size="small" text @click="emit('update:modelValue', false)">关闭</el-button>
          </div>
        </div>
        <div class="ai-subtitle">
          仅执行行业无关的只读点位检索、实时状态诊断、历史趋势绘图与告警查询（{{ status?.engine || 'LangChain4j' }}）
        </div>
      </div>

      <!-- Quick Prompts -->
      <div class="ai-prompts">
        <span class="prompt-label">快捷提问：</span>
        <button
          v-for="p in QUICK_PROMPTS"
          :key="p"
          class="prompt-chip"
          :disabled="loading || !projectId"
          @click="sendQuestion(p)"
        >
          {{ p }}
        </button>
      </div>

      <!-- Messages -->
      <div ref="scrollEl" class="ai-messages">
        <div v-if="!projectId" class="ai-empty">
          请先在顶部选择一个工程项目后再使用 AI 问数助手。
        </div>
        <div v-else-if="messages.length === 0" class="ai-empty">
          <div class="empty-title">你可以用自然语言直接查询当前工程的任意数据</div>
          <div class="empty-desc">
            例如查看资产目录、检索某类物理量/开关量实时值（含质量码校验）、生成多点位历史趋势折线图，或排查近期报警。
          </div>
        </div>

        <div
          v-for="(msg, idx) in messages"
          :key="idx"
          class="msg-row"
          :class="msg.role"
        >
          <div class="msg-bubble">
            <div class="msg-meta">
              <span>{{ msg.role === 'user' ? '我' : 'AI 助手' }}</span>
              <span v-if="msg.latencyMs" class="msg-latency">{{ msg.latencyMs }} ms</span>
            </div>

            <div class="msg-text" v-html="formatMessageHtml(msg.content)"></div>

            <!-- Tool Calls Trace -->
            <div v-if="msg.toolCalls && msg.toolCalls.length > 0" class="msg-tools">
              <div class="section-label">调用工具轨迹：</div>
              <div class="tool-chips">
                <el-tooltip
                  v-for="(tc, tIdx) in msg.toolCalls"
                  :key="tIdx"
                  :content="`${tc.name}(${tc.arguments || ''}) → ${tc.summary || ''}`"
                  placement="top"
                >
                  <span class="tool-chip">⚙ {{ tc.name }}</span>
                </el-tooltip>
              </div>
            </div>

            <!-- Referenced Tags Snapshot Chips -->
            <div v-if="msg.referencedTags && msg.referencedTags.length > 0" class="msg-tags">
              <div class="section-label">引用测点快照（{{ msg.referencedTags.length }}）：</div>
              <div class="tag-grid">
                <div v-for="tag in msg.referencedTags.slice(0, 8)" :key="tag.tagId" class="tag-mini-card">
                  <div class="tag-mini-top">
                    <span class="tag-mini-name" :title="tag.tagCode">{{ tag.tagName }}</span>
                    <span class="quality-badge" :class="qualityClass(tag.quality)">
                      {{ qualityLabel(tag.quality) }}
                    </span>
                  </div>
                  <div class="tag-mini-val">
                    {{ tag.value === null || tag.value === undefined ? '--' : tag.value }}
                    <span v-if="tag.unit" class="tag-mini-unit">{{ tag.unit }}</span>
                  </div>
                </div>
              </div>
            </div>

            <!-- Embedded ECharts Trend Chart -->
            <AiTrendChart
              v-if="msg.chartSeries && msg.chartSeries.length > 0"
              :series="msg.chartSeries"
              :is-dark="isDark"
            />
          </div>
        </div>

        <div v-if="loading" class="msg-row assistant">
          <div class="msg-bubble loading-bubble">正在检索工程资产与实时/历史数据...</div>
        </div>
      </div>

      <!-- Input Box -->
      <div class="ai-input-area">
        <el-input
          v-model="draft"
          type="textarea"
          :rows="2"
          resize="none"
          placeholder="输入自然语言问题，例如：查看当前工程资产分布与近期报警（Enter 发送，Shift+Enter 换行）"
          :disabled="loading || !projectId"
          @keydown.enter.exact.prevent="submitDraft"
        />
        <div class="input-footer">
          <span class="read-only-hint">只读安全模式 · 严禁下发设备控制指令</span>
          <el-button
            type="primary"
            size="small"
            :loading="loading"
            :disabled="!draft.trim() || !projectId"
            @click="submitDraft"
          >
            发送提问
          </el-button>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { nextTick, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import {
  platformApi,
  type AiChartSeries,
  type AiReferencedTag,
  type AiStatusResponse,
  type AiToolTrace
} from '../api/platform';
import AiTrendChart from './AiTrendChart.vue';

interface UiMessage {
  role: 'user' | 'assistant';
  content: string;
  latencyMs?: number;
  toolCalls?: AiToolTrace[];
  referencedTags?: AiReferencedTag[];
  chartSeries?: AiChartSeries[];
}

const props = defineProps<{
  modelValue: boolean;
  projectId: string;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
}>();

const QUICK_PROMPTS = [
  '当前工程有哪些资产节点？',
  '列出主要模拟量测点及当前状态',
  '对比最近1小时模拟量变化趋势',
  '现在有哪些告警或异常点位？'
];

const status = ref<AiStatusResponse | null>(null);
const messages = ref<UiMessage[]>([]);
const draft = ref('');
const loading = ref(false);
const scrollEl = ref<HTMLElement | null>(null);
let chatSeq = 0;

async function loadStatus() {
  try {
    status.value = await platformApi.aiStatus();
  } catch {
    status.value = null;
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      loadStatus();
    }
  }
);

watch(
  () => props.projectId,
  () => {
    chatSeq++;
    loading.value = false;
    messages.value = [];
  }
);

function clearMessages() {
  chatSeq++;
  messages.value = [];
}

function submitDraft() {
  const q = draft.value.trim();
  if (!q || loading.value || !props.projectId) return;
  draft.value = '';
  sendQuestion(q);
}

async function sendQuestion(question: string) {
  if (!props.projectId) {
    ElMessage.warning('请先选择工程项目');
    return;
  }
  const targetProjectId = props.projectId;
  const seq = ++chatSeq;
  const historyPayload = messages.value.slice(-8).map((m) => ({
    role: m.role,
    content: m.content
  }));

  messages.value.push({ role: 'user', content: question });
  loading.value = true;
  await scrollToBottom();

  try {
    const res = await platformApi.aiChat({
      projectId: targetProjectId,
      question,
      history: historyPayload
    });
    if (seq !== chatSeq || props.projectId !== targetProjectId) {
      return;
    }
    messages.value.push({
      role: 'assistant',
      content: res.reply,
      latencyMs: res.latencyMs,
      toolCalls: res.toolCalls,
      referencedTags: res.referencedTags,
      chartSeries: res.chartSeries
    });
  } catch (e: any) {
    if (seq !== chatSeq || props.projectId !== targetProjectId) {
      return;
    }
    messages.value.push({
      role: 'assistant',
      content: `请求失败：${e?.message || '未知错误'}，请检查后端服务是否正常运行。`
    });
  } finally {
    if (seq === chatSeq) {
      loading.value = false;
      await scrollToBottom();
    }
  }
}

async function scrollToBottom() {
  await nextTick();
  if (scrollEl.value) {
    scrollEl.value.scrollTop = scrollEl.value.scrollHeight;
  }
}

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

function formatMessageHtml(raw: string): string {
  const escaped = escapeHtml(raw || '');
  return escaped
    .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
    .replace(/`([^`]+)`/g, '<code class="inline-code">$1</code>')
    .replace(/\n/g, '<br/>');
}

function qualityLabel(quality: string): string {
  const map: Record<string, string> = {
    GOOD: '正常',
    STALE: '未更新',
    BAD: '异常',
    COMM_LOST: '断线',
    TIMEOUT: '超时',
    UNCERTAIN: '存疑',
    DISABLED: '停用'
  };
  return map[quality] || quality || '未知';
}

function qualityClass(quality: string): string {
  if (quality === 'GOOD') return 'q-good';
  if (quality === 'STALE' || quality === 'UNCERTAIN') return 'q-warn';
  return 'q-bad';
}
</script>

<style scoped>
.ai-panel {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--ind-card-bg, #ffffff);
  color: var(--ind-text-main, #0f172a);
}

.ai-panel.dark {
  background: #0f172a;
  color: #e2e8f0;
}

.ai-header {
  padding: 14px 16px 10px;
  border-bottom: 1px solid var(--ind-border, #e2e8f0);
}

.ai-title-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.ai-title-group {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ai-spark {
  color: #38bdf8;
  font-size: 16px;
}

.ai-title {
  font-size: 15px;
  font-weight: 700;
}

.ai-subtitle {
  margin-top: 6px;
  font-size: 11px;
  color: var(--ind-text-sub, #64748b);
}

.ai-prompts {
  padding: 10px 16px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  border-bottom: 1px solid var(--ind-border, #e2e8f0);
}

.prompt-label {
  font-size: 11px;
  color: var(--ind-text-sub, #64748b);
}

.prompt-chip {
  border: 1px solid var(--ind-border, #cbd5e1);
  background: transparent;
  color: var(--ind-text-main, #334155);
  font-size: 11px;
  padding: 4px 9px;
  border-radius: 999px;
  cursor: pointer;
  transition: all 0.15s;
}

.ai-panel.dark .prompt-chip {
  color: #cbd5e1;
  border-color: #334155;
}

.prompt-chip:hover:not(:disabled) {
  border-color: #0284c7;
  color: #0284c7;
}

.prompt-chip:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.ai-messages {
  flex: 1;
  overflow-y: auto;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.ai-empty {
  margin: auto 0;
  text-align: center;
  padding: 24px 16px;
  color: var(--ind-text-sub, #64748b);
}

.empty-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 6px;
  color: var(--ind-text-main, #334155);
}

.ai-panel.dark .empty-title {
  color: #e2e8f0;
}

.empty-desc {
  font-size: 12px;
  line-height: 1.6;
}

.msg-row {
  display: flex;
}

.msg-row.user {
  justify-content: flex-end;
}

.msg-row.assistant {
  justify-content: flex-start;
}

.msg-bubble {
  max-width: 96%;
  padding: 10px 12px;
  border-radius: 10px;
  font-size: 13px;
  line-height: 1.6;
  border: 1px solid var(--ind-border, #e2e8f0);
  background: var(--ind-bg, #f8fafc);
}

.ai-panel.dark .msg-bubble {
  background: #1e293b;
  border-color: #334155;
}

.msg-row.user .msg-bubble {
  background: rgba(14, 165, 233, 0.12);
  border-color: rgba(14, 165, 233, 0.35);
}

.msg-meta {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  font-weight: 600;
  color: var(--ind-text-sub, #64748b);
  margin-bottom: 4px;
}

.msg-latency {
  font-weight: 400;
}

.msg-text :deep(.inline-code) {
  padding: 1px 5px;
  border-radius: 4px;
  font-size: 12px;
  background: rgba(148, 163, 184, 0.2);
}

.msg-tools,
.msg-tags {
  margin-top: 8px;
}

.section-label {
  font-size: 11px;
  color: var(--ind-text-sub, #64748b);
  margin-bottom: 4px;
}

.tool-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.tool-chip {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 5px;
  background: rgba(56, 189, 248, 0.14);
  color: #0284c7;
}

.ai-panel.dark .tool-chip {
  color: #7dd3fc;
}

.tag-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}

.tag-mini-card {
  padding: 6px 8px;
  border-radius: 6px;
  border: 1px solid var(--ind-border, #cbd5e1);
  background: var(--ind-card-bg, #ffffff);
}

.ai-panel.dark .tag-mini-card {
  background: #0f172a;
  border-color: #334155;
}

.tag-mini-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 4px;
}

.tag-mini-name {
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tag-mini-val {
  margin-top: 2px;
  font-size: 13px;
  font-weight: 700;
}

.tag-mini-unit {
  font-size: 11px;
  font-weight: 400;
  color: var(--ind-text-sub, #64748b);
}

.quality-badge {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  flex-shrink: 0;
}

.q-good {
  background: rgba(16, 185, 129, 0.16);
  color: #10b981;
}

.q-warn {
  background: rgba(245, 158, 11, 0.18);
  color: #f59e0b;
}

.q-bad {
  background: rgba(239, 68, 68, 0.18);
  color: #ef4444;
}

.loading-bubble {
  font-style: italic;
  color: var(--ind-text-sub, #64748b);
}

.ai-input-area {
  padding: 10px 16px 14px;
  border-top: 1px solid var(--ind-border, #e2e8f0);
}

.input-footer {
  margin-top: 8px;
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.read-only-hint {
  font-size: 11px;
  color: var(--ind-text-sub, #64748b);
}
</style>

<style>
.ai-drawer .el-drawer__body {
  padding: 0;
  overflow: hidden;
}
</style>
