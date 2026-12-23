package com.industrial.common.exception;

/**
 * 平台统一业务与运行异常。
 */
public class PlatformException extends RuntimeException {
    private final String errorCode;

    public PlatformException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public PlatformException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
