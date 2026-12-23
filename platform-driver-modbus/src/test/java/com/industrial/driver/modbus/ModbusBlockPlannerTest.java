package com.industrial.driver.modbus;

import com.industrial.common.model.ValueType;
import com.industrial.driver.api.ReadAddress;
import com.industrial.driver.modbus.ModbusAddressParser.Area;
import com.industrial.driver.modbus.ModbusBlockPlanner.DataBlock;
import com.industrial.driver.modbus.ModbusBlockPlanner.PlannedItem;
import com.industrial.driver.modbus.ModbusRegisterCodec.WordOrder;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModbusBlockPlannerTest {

    @Test
    void shouldMergeAcrossSmallGapsAndPrevent32BitTearingAtPacketBoundary() {
        // 模拟：HR:0 (INT16), HR:3 (空洞=2 <= 5, 应合并), HR:117 (32位 FLOAT32 占 117..118 共 2 字)
        // 若 maxPacketWords=118，包1 已有 0..116 (117字)，HR:117 塞入将达 119 字 > 118，必须整体切到包2！
        List<PlannedItem> items = List.of(
            item("b1", "HR:0", ValueType.INT16),
            item("b2", "HR:3", ValueType.INT16),
            item("b3", "HR:117", ValueType.FLOAT32)
        );

        List<DataBlock> blocks = ModbusBlockPlanner.plan(items, 5, 118, 16, 1000);
        assertEquals(2, blocks.size());

        DataBlock block1 = blocks.get(0);
        assertEquals(Area.HOLDING_REGISTER, block1.area());
        assertEquals(0, block1.startOffset());
        assertEquals(4, block1.count()); // 0..3
        assertEquals(2, block1.items().size());

        DataBlock block2 = blocks.get(1);
        assertEquals(117, block2.startOffset());
        assertEquals(2, block2.count()); // 32位浮点完整留在包2
        assertEquals(1, block2.items().size());
    }

    @Test
    void shouldDecodeFloat32AndBitInWordFromBlockWords() {
        float expected = 35.6f;
        int rawBits = Float.floatToIntBits(expected);
        int hi = (rawBits >>> 16) & 0xFFFF;
        int lo = rawBits & 0xFFFF;

        int[] words = new int[] { 0b0000_0101, hi, lo }; // offset 100: bit0=true, bit1=false, bit2=true; offset 101..102: float

        var bit0 = ModbusAddressParser.parse("%MX100.0", ValueType.BOOLEAN, true);
        var bit1 = ModbusAddressParser.parse("%MX100.1", ValueType.BOOLEAN, true);
        var flt = ModbusAddressParser.parse("HR:101", ValueType.FLOAT32, true);

        assertEquals(true, ModbusRegisterCodec.decodeFromWords(words, 100, bit0, WordOrder.BIG_ENDIAN));
        assertEquals(false, ModbusRegisterCodec.decodeFromWords(words, 100, bit1, WordOrder.BIG_ENDIAN));
        assertEquals(expected, (Float) ModbusRegisterCodec.decodeFromWords(words, 100, flt, WordOrder.BIG_ENDIAN), 0.0001f);
    }

    private static PlannedItem item(String id, String addr, ValueType type) {
        return new PlannedItem(
            new ReadAddress(id, addr, type, Map.of()),
            ModbusAddressParser.parse(addr, type, false)
        );
    }
}
