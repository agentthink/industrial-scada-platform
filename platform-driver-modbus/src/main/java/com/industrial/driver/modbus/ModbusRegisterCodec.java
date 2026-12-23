package com.industrial.driver.modbus;

import com.industrial.common.model.ValueType;
import com.industrial.driver.modbus.ModbusAddressParser.ParsedAddress;

/**
 * Modbus 寄存器块内存解码器：从连续读取的字数组中按偏移与字序原子解码。
 */
public final class ModbusRegisterCodec {
    private ModbusRegisterCodec() {}

    public enum WordOrder {
        /** 高字在前（标准大端 ABCD） */
        BIG_ENDIAN,
        /** 低字在前（字交换 CDAB，常见于部分仪表与国产 PLC） */
        LITTLE_ENDIAN_WORD_SWAP
    }

    public static Object decodeFromWords(int[] words, int blockStartOffset, ParsedAddress parsed, WordOrder wordOrder) {
        int idx = parsed.offset() - blockStartOffset;
        if (idx < 0 || idx + parsed.wordCount() > words.length) {
            throw new IndexOutOfBoundsException("Offset out of decoded block bounds: " + parsed.offset());
        }

        if (parsed.isBitInWord()) {
            int word = words[idx];
            return ((word >> parsed.bitIndex()) & 1) == 1;
        }

        ValueType type = parsed.valueType();
        if (type == ValueType.BOOLEAN) {
            return (words[idx] & 0xFFFF) != 0;
        }
        if (type == ValueType.INT16) {
            return (short) (words[idx] & 0xFFFF);
        }
        if (type == ValueType.INT32) {
            return combine32(words[idx], words[idx + 1], wordOrder);
        }
        if (type == ValueType.FLOAT32) {
            int bits = combine32(words[idx], words[idx + 1], wordOrder);
            return Float.intBitsToFloat(bits);
        }
        if (type == ValueType.INT64) {
            long hi = combine32(words[idx], words[idx + 1], wordOrder) & 0xFFFFFFFFL;
            long lo = combine32(words[idx + 2], words[idx + 3], wordOrder) & 0xFFFFFFFFL;
            return wordOrder == WordOrder.BIG_ENDIAN ? (hi << 32) | lo : (lo << 32) | hi;
        }
        if (type == ValueType.FLOAT64) {
            long hi = combine32(words[idx], words[idx + 1], wordOrder) & 0xFFFFFFFFL;
            long lo = combine32(words[idx + 2], words[idx + 3], wordOrder) & 0xFFFFFFFFL;
            long bits = wordOrder == WordOrder.BIG_ENDIAN ? (hi << 32) | lo : (lo << 32) | hi;
            return Double.longBitsToDouble(bits);
        }
        return (short) (words[idx] & 0xFFFF);
    }

    private static int combine32(int w0, int w1, WordOrder order) {
        int u0 = w0 & 0xFFFF;
        int u1 = w1 & 0xFFFF;
        return order == WordOrder.BIG_ENDIAN
            ? (u0 << 16) | u1
            : (u1 << 16) | u0;
    }
}
