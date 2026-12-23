package com.industrial.common.model;

/**
 * 工业数据质量码：严格区分数值本身与数据可信度，禁止将通信异常或空值伪装为 GOOD 或 0。
 */
public enum QualityCode {
    /** 本次采集成功且工程值有效 */
    GOOD,
    /** 值存在但可信度存疑（如转换溢出或边界异常） */
    UNCERTAIN,
    /** 设备返回错误或协议解析失败 */
    BAD,
    /** 通信连接丢失 */
    COMM_LOST,
    /** 本次读取超时 */
    TIMEOUT,
    /** 超过最大新鲜度，当前值已过期 */
    STALE,
    /** 点位或采集任务已被禁用 */
    DISABLED
}
