package com.industrial.driver.api;

/**
 * 数据源连接状态机枚举。
 */
public enum ConnectionState {
    IDLE,
    CONNECTING,
    CONNECTED,
    READING,
    DISCONNECTED,
    BACKOFF
}
