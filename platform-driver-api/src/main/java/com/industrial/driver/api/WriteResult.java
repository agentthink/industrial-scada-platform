package com.industrial.driver.api;

public record WriteResult(boolean success, String errorCode, String errorMessage) {
    public static WriteResult ok() {
        return new WriteResult(true, null, null);
    }

    public static WriteResult unsupported(String message) {
        return new WriteResult(false, "WRITE_UNSUPPORTED", message);
    }

    public static WriteResult failure(String errorCode, String errorMessage) {
        return new WriteResult(false, errorCode, errorMessage);
    }
}
