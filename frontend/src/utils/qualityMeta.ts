export interface QualityMeta {
  code: string;
  label: string;
  desc: string;
  elType: 'success' | 'warning' | 'danger' | 'info';
  badgeClass: string;
  borderClass: string;
}

export const QUALITY_LIST: QualityMeta[] = [
  {
    code: 'GOOD',
    label: '正常',
    desc: '已从 PLC 成功采集并校验通过，数值实时有效。',
    elType: 'success',
    badgeClass: 'qb-good',
    borderClass: 'q-border-good'
  },
  {
    code: 'STALE',
    label: '未更新',
    desc: '尚未收到该点位的实时推送，或超过采集周期未刷新（数据已过期）。',
    elType: 'warning',
    badgeClass: 'qb-stale',
    borderClass: 'q-border-stale'
  },
  {
    code: 'COMM_LOST',
    label: '通信中断',
    desc: '与 PLC / 数据源的连接断开或无法建立连接，请检查网络或端口。',
    elType: 'danger',
    badgeClass: 'qb-bad',
    borderClass: 'q-border-bad'
  },
  {
    code: 'TIMEOUT',
    label: '读取超时',
    desc: '连接已建立，但 PLC 在超时时间内未返回应答报文。',
    elType: 'warning',
    badgeClass: 'qb-stale',
    borderClass: 'q-border-stale'
  },
  {
    code: 'BAD',
    label: '点位异常',
    desc: '寄存器地址越界、格式错误或数据类型解码失败。',
    elType: 'danger',
    badgeClass: 'qb-bad',
    borderClass: 'q-border-bad'
  },
  {
    code: 'UNCERTAIN',
    label: '存疑',
    desc: '数值存在但可信度存疑（如越界、非有限数或空原始值）。',
    elType: 'warning',
    badgeClass: 'qb-stale',
    borderClass: 'q-border-stale'
  },
  {
    code: 'DISABLED',
    label: '已停用',
    desc: '该点位或所属采集分组当前处于禁用状态，不参与采集。',
    elType: 'info',
    badgeClass: 'qb-disabled',
    borderClass: 'q-border-stale'
  }
];

const BY_CODE = new Map<string, QualityMeta>(QUALITY_LIST.map((item) => [item.code, item]));

export function getQualityMeta(quality?: string | null): QualityMeta {
  if (!quality) return BY_CODE.get('STALE')!;
  return BY_CODE.get(quality.toUpperCase()) || BY_CODE.get('STALE')!;
}
