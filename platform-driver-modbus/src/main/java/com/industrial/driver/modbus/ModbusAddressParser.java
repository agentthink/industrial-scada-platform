package com.industrial.driver.modbus;

import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.ValueType;

/**
 * 通用 Modbus 地址解析器：
 * 1) 平台标准语法（0-based）：HR:0, HR:0.3(字内位), COIL:0, IR:0, DI:0
 * 2) IEC 61131-3 兼容映射：%MW20500, %MX20400.0, %IX20.0, %QX40.0
 */
public final class ModbusAddressParser {
    private ModbusAddressParser() {}

    public enum Area {
        HOLDING_REGISTER,
        INPUT_REGISTER,
        COIL,
        DISCRETE_INPUT
    }

    public record ParsedAddress(
        Area area,
        int offset,
        int wordCount,
        int bitIndex, // -1 表示非字内位提取
        ValueType valueType
    ) {
        public boolean isBitInWord() {
            return bitIndex >= 0;
        }
    }

    public static ParsedAddress parse(String rawAddress, ValueType expectedType, boolean iecMxAsHoldingBit) {
        if (rawAddress == null || rawAddress.isBlank()) {
            throw new PlatformException("MODBUS_INVALID_ADDRESS", "Address must not be blank");
        }
        String addr = rawAddress.trim().toUpperCase();
        ValueType type = expectedType == null ? ValueType.INT16 : expectedType;

        if (addr.startsWith("%MW")) {
            int offset = parseInt(addr.substring(3), rawAddress);
            return new ParsedAddress(Area.HOLDING_REGISTER, offset, wordCount(type), -1, type);
        }
        if (addr.startsWith("%MX")) {
            int maxBit = iecMxAsHoldingBit ? 15 : 7;
            int[] byteBit = parseByteBit(addr.substring(3), rawAddress, maxBit);
            if (iecMxAsHoldingBit) {
                return new ParsedAddress(Area.HOLDING_REGISTER, byteBit[0], 1, byteBit[1], ValueType.BOOLEAN);
            }
            return new ParsedAddress(Area.COIL, byteBit[0] * 8 + byteBit[1], 1, -1, ValueType.BOOLEAN);
        }
        if (addr.startsWith("%IX")) {
            int[] byteBit = parseByteBit(addr.substring(3), rawAddress, 7);
            return new ParsedAddress(Area.DISCRETE_INPUT, byteBit[0] * 8 + byteBit[1], 1, -1, ValueType.BOOLEAN);
        }
        if (addr.startsWith("%QX")) {
            int[] byteBit = parseByteBit(addr.substring(3), rawAddress, 7);
            return new ParsedAddress(Area.COIL, byteBit[0] * 8 + byteBit[1], 1, -1, ValueType.BOOLEAN);
        }

        int colon = addr.indexOf(':');
        if (colon <= 0 || colon == addr.length() - 1) {
            throw new PlatformException("MODBUS_INVALID_ADDRESS", "Unsupported Modbus address: " + rawAddress);
        }
        String prefix = addr.substring(0, colon);
        String body = addr.substring(colon + 1);

        return switch (prefix) {
            case "HR" -> parseRegisterAddress(Area.HOLDING_REGISTER, body, rawAddress, type);
            case "IR" -> parseRegisterAddress(Area.INPUT_REGISTER, body, rawAddress, type);
            case "COIL" -> new ParsedAddress(Area.COIL, nonNegativeInt(body, rawAddress), 1, -1, ValueType.BOOLEAN);
            case "DI" -> new ParsedAddress(Area.DISCRETE_INPUT, nonNegativeInt(body, rawAddress), 1, -1, ValueType.BOOLEAN);
            default -> throw new PlatformException("MODBUS_INVALID_ADDRESS", "Unknown Modbus prefix: " + prefix);
        };
    }

    private static ParsedAddress parseRegisterAddress(Area area, String body, String raw, ValueType type) {
        int dot = body.indexOf('.');
        if (dot > 0) {
            int reg = nonNegativeInt(body.substring(0, dot), raw);
            int bit = parseInt(body.substring(dot + 1), raw);
            if (bit < 0 || bit > 15) {
                throw new PlatformException("MODBUS_INVALID_ADDRESS", "Register bit index must be 0..15: " + raw);
            }
            return new ParsedAddress(area, reg, 1, bit, ValueType.BOOLEAN);
        }
        return new ParsedAddress(area, nonNegativeInt(body, raw), wordCount(type), -1, type);
    }

    public static int wordCount(ValueType type) {
        if (type == null) return 1;
        return switch (type) {
            case INT32, FLOAT32 -> 2;
            case INT64, FLOAT64 -> 4;
            default -> 1;
        };
    }

    private static int nonNegativeInt(String s, String raw) {
        int v = parseInt(s, raw);
        if (v < 0) {
            throw new PlatformException("MODBUS_INVALID_ADDRESS", "Negative offset in address: " + raw);
        }
        return v;
    }

    private static int parseInt(String s, String raw) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new PlatformException("MODBUS_INVALID_ADDRESS", "Invalid numeric offset in address: " + raw);
        }
    }

    private static int[] parseByteBit(String body, String raw, int maxBit) {
        int dot = body.indexOf('.');
        if (dot <= 0) {
            return new int[] { nonNegativeInt(body, raw), 0 };
        }
        int byteIdx = nonNegativeInt(body.substring(0, dot), raw);
        int bitIdx = parseInt(body.substring(dot + 1), raw);
        if (bitIdx < 0 || bitIdx > maxBit) {
            throw new PlatformException("MODBUS_INVALID_ADDRESS", "Bit index must be 0.." + maxBit + " in address: " + raw);
        }
        return new int[] { byteIdx, bitIdx };
    }
}
