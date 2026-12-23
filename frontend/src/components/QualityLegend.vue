<template>
  <el-popover placement="bottom-end" :width="340" trigger="hover">
    <template #reference>
      <el-button size="small" plain class="legend-btn">? 状态说明</el-button>
    </template>
    <div class="legend-box">
      <div class="legend-title">点位质量状态说明</div>
      <div v-for="item in QUALITY_LIST" :key="item.code" class="legend-row">
        <el-tag size="small" :type="item.elType" class="legend-tag">{{ item.label }}</el-tag>
        <div class="legend-info">
          <div class="legend-code">{{ item.code }}</div>
          <div class="legend-desc">{{ item.desc }}</div>
        </div>
      </div>
    </div>
  </el-popover>
</template>

<script setup lang="ts">
import { QUALITY_LIST } from '../utils/qualityMeta';
</script>

<style scoped>
.legend-btn {
  font-size: 12px;
}
.legend-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.legend-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ind-text);
  padding-bottom: 4px;
  border-bottom: 1px solid var(--ind-border);
}
.legend-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
.legend-tag {
  flex-shrink: 0;
  min-width: 64px;
  justify-content: center;
}
.legend-info {
  font-size: 12px;
  line-height: 1.4;
}
.legend-code {
  font-family: monospace;
  font-size: 11px;
  color: var(--ind-text-muted);
}
.legend-desc {
  color: var(--ind-text-sub);
}
</style>
