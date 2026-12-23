package com.industrial.driver.api;

/**
 * 驱动连接尝试结果。
 */
public record ConnectionResult(
    boolean success,
    String errorCode,
    String errorMessage
) {
    public static ConnectionResult ok() {
        return new ConnectionResult(true, null, null);
    }

    public static ConnectionResult failure(String errorCode, String errorMessage) {
        return new ConnectionResult(false, errorCode, errorMessage);
    }
}
