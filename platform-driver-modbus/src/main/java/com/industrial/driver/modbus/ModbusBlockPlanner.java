package com.industrial.driver.modbus;

import com.industrial.driver.api.ReadAddress;
import com.industrial.driver.modbus.ModbusAddressParser.Area;
import com.industrial.driver.modbus.ModbusAddressParser.ParsedAddress;

import java.util.*;

/**
 * 通用 Modbus 连续数据块聚合算法：
 * 1. 按功能区分组并按起始偏移升序排序；
 * 2. 空洞容忍合并（maxGapWords），减少工控网络 RTT 往返；
 * 3. 单包长度上限截断（maxPacketWords，默认寄存器 118 字）；
 * 4. 32/64 位防边界截断保护：若完整塞入当前多字点位会超限，则整体留给下一包，杜绝数据撕裂。
 */
public final class ModbusBlockPlanner {
    private ModbusBlockPlanner() {}

    public record PlannedItem(ReadAddress address, ParsedAddress parsed) {}

    public record DataBlock(
        int blockId,
        Area area,
        int startOffset,
        int count,
        List<PlannedItem> items
    ) {}

    public static List<DataBlock> plan(
        List<PlannedItem> items,
        int maxRegisterGapWords,
        int maxRegisterPacketWords,
        int maxBitGap,
        int maxBitPacket
    ) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }

        Map<Area, List<PlannedItem>> byArea = new EnumMap<>(Area.class);
        for (PlannedItem item : items) {
            byArea.computeIfAbsent(item.parsed().area(), k -> new ArrayList<>()).add(item);
        }

        List<DataBlock> allBlocks = new ArrayList<>();
        int blockSeq = 1;

        for (Map.Entry<Area, List<PlannedItem>> entry : byArea.entrySet()) {
            Area area = entry.getKey();
            List<PlannedItem> areaItems = entry.getValue();
            areaItems.sort(Comparator.comparingInt(it -> it.parsed().offset()));

            boolean isBitArea = (area == Area.COIL || area == Area.DISCRETE_INPUT);
            int maxGap = isBitArea ? maxBitGap : maxRegisterGapWords;
            int maxPacket = isBitArea ? maxBitPacket : maxRegisterPacketWords;

            int currentStart = -1;
            int currentEnd = -1;
            List<PlannedItem> currentItems = new ArrayList<>();

            for (PlannedItem item : areaItems) {
                int regStart = item.parsed().offset();
                int regEnd = regStart + item.parsed().wordCount();

                if (currentItems.isEmpty()) {
                    currentStart = regStart;
                    currentEnd = regEnd;
                    currentItems.add(item);
                    continue;
                }

                int gap = regStart - currentEnd;
                int potentialEnd = Math.max(currentEnd, regEnd);
                int potentialCount = potentialEnd - currentStart;

                // 超过空洞容忍或超过单包上限时立即封包，确保多字点位不被截断
                if (gap > maxGap || potentialCount > maxPacket) {
                    allBlocks.add(new DataBlock(blockSeq++, area, currentStart, currentEnd - currentStart, List.copyOf(currentItems)));
                    currentStart = regStart;
                    currentEnd = regEnd;
                    currentItems.clear();
                    currentItems.add(item);
                } else {
                    currentItems.add(item);
                    currentEnd = potentialEnd;
                }
            }

            if (!currentItems.isEmpty()) {
                allBlocks.add(new DataBlock(blockSeq++, area, currentStart, currentEnd - currentStart, List.copyOf(currentItems)));
            }
        }

        return allBlocks;
    }
}
