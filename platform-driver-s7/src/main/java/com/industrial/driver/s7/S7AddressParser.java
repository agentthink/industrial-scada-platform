package com.industrial.driver.s7;

import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.ValueType;

/**
 * 西门子 S7 地址解析器：
 * 支持标准块语法（DB1.DBX0.0 / DB1.DBW2 / DB1.DBD4 / M0.0 / I0.0 / Q0.0）
 * 并兼容 IEC 61131-3 地址（%MX / %MW / %IX / %QX）。
 */
public final class S7AddressParser {
    private S7AddressParser() {}

    public static String toPlc4xTag(String rawAddress, ValueType expectedType) {
        if (rawAddress == null || rawAddress.isBlank()) {
            throw new PlatformException("S7_INVALID_ADDRESS", "Address must not be blank");
        }
        String addr = rawAddress.trim().toUpperCase();
        if (!addr.startsWith("%")) {
            addr = "%" + addr;
        }
        if (addr.contains(":")) {
            int colon = addr.indexOf(':');
            if (colon <= 1 || colon >= addr.length() - 1) {
                throw new PlatformException("S7_INVALID_ADDRESS", "Invalid S7 address syntax: " + rawAddress);
            }
            return addr;
        }
        String s7Type = mapS7Type(addr, expectedType);
        return addr + ":" + s7Type;
    }

    private static String mapS7Type(String addr, ValueType expectedType) {
        if (addr.contains(".DBX") || addr.startsWith("%MX") || addr.startsWith("%IX") || addr.startsWith("%QX")
            || addr.matches("%[MIQ]\\d+\\.\\d+") || expectedType == ValueType.BOOLEAN) {
            return "BOOL";
        }
        if (expectedType == null) {
            if (addr.contains(".DBD")) return "REAL";
            if (addr.contains(".DBW") || addr.startsWith("%MW")) return "INT";
            return "INT";
        }
        return switch (expectedType) {
            case BOOLEAN -> "BOOL";
            case INT16 -> "INT";
            case INT32 -> "DINT";
            case INT64 -> "LINT";
            case FLOAT32 -> "REAL";
            case FLOAT64 -> "LREAL";
            case STRING -> "STRING";
            default -> throw new PlatformException("S7_INVALID_ADDRESS", "Unsupported S7 value type: " + expectedType);
        };
    }
}
