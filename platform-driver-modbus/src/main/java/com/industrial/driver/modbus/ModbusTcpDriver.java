package com.industrial.driver.modbus;

import com.industrial.common.model.QualityCode;
import com.industrial.common.model.ValueType;
import com.industrial.driver.api.*;
import com.industrial.driver.modbus.ModbusAddressParser.Area;
import com.industrial.driver.modbus.ModbusAddressParser.ParsedAddress;
import com.industrial.driver.modbus.ModbusBlockPlanner.DataBlock;
import com.industrial.driver.modbus.ModbusBlockPlanner.PlannedItem;
import com.industrial.driver.modbus.ModbusRegisterCodec.WordOrder;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Modbus TCP 协议驱动实现：
 * - 每个 DataSource 独立实例，严禁跨设备共享连接；
 * - 内置通用 DataBlock 聚合分包算法（空洞容忍 + 单包上限 + 32/64位防撕裂边界保护）。
 */
public class ModbusTcpDriver implements IndustrialDriver {
    private static final Logger log = LoggerFactory.getLogger(ModbusTcpDriver.class);

    public static final String DRIVER_ID = "modbus-tcp";
    private static final DriverDescriptor DESCRIPTOR = new DriverDescriptor(
        DRIVER_ID,
        "Modbus TCP Driver (Block Aggregated)",
        "0.1.0",
        Set.of("MODBUS_TCP"),
        Set.of(ValueType.BOOLEAN, ValueType.INT16, ValueType.INT32, ValueType.INT64, ValueType.FLOAT32, ValueType.FLOAT64),
        true,
        false,
        false
    );

    private DriverConfig config;
    private volatile ConnectionState state = ConnectionState.IDLE;
    private volatile PlcConnection connection;
    private volatile Instant lastSuccessTime;
    private final AtomicLong totalReads = new AtomicLong();
    private final AtomicLong failedReads = new AtomicLong();

    private int maxGapWords = 5;
    private int maxPacketWords = 118;
    private int maxBitGap = 16;
    private int maxBitPacket = 1000;
    private boolean iecMxAsHoldingBit = false;
    private WordOrder wordOrder = WordOrder.BIG_ENDIAN;

    @Override
    public DriverDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public void initialize(DriverConfig config) {
        this.config = Objects.requireNonNull(config, "DriverConfig must not be null");
        Map<String, Object> props = config.connectionProperties() != null ? config.connectionProperties() : Map.of();
        this.maxGapWords = intProp(props, "maxGapWords", 5);
        this.maxPacketWords = intProp(props, "maxPacketWords", 118);
        this.maxBitGap = intProp(props, "maxBitGap", 16);
        this.maxBitPacket = intProp(props, "maxBitPacket", 1000);
        this.iecMxAsHoldingBit = Boolean.parseBoolean(String.valueOf(props.getOrDefault("iecMxAsHoldingBit", "false")));
        this.wordOrder = "CDAB".equalsIgnoreCase(String.valueOf(props.getOrDefault("wordOrder", "ABCD")))
            ? WordOrder.LITTLE_ENDIAN_WORD_SWAP
            : WordOrder.BIG_ENDIAN;
        this.state = ConnectionState.IDLE;
    }

    @Override
    public synchronized ConnectionResult connect() {
        if (config == null) {
            return ConnectionResult.failure("NOT_INITIALIZED", "Driver not initialized");
        }
        disconnect();
        this.state = ConnectionState.CONNECTING;
        try {
            Map<String, Object> props = config.connectionProperties() != null ? config.connectionProperties() : Map.of();
            String host = String.valueOf(props.getOrDefault("host", "127.0.0.1"));
            int port = intProp(props, "port", 502);
            int unitId = intProp(props, "unitId", 1);
            String url = String.format("modbus-tcp:tcp://%s:%d?unit-identifier=%d", host, port, unitId);

            this.connection = PlcDriverManager.getDefault().getConnectionManager().getConnection(url);
            if (!connection.isConnected()) {
                connection.connect();
            }
            this.state = ConnectionState.CONNECTED;
            return ConnectionResult.ok();
        } catch (Exception e) {
            if (this.connection != null) {
                try {
                    this.connection.close();
                } catch (Exception ignored) {
                    // ignore close failure on failed connect
                }
                this.connection = null;
            }
            this.state = ConnectionState.DISCONNECTED;
            log.warn("Modbus connect failed for dataSource={}: {}", config.dataSourceId(), e.getMessage());
            return ConnectionResult.failure("MODBUS_CONNECT_FAILED", e.getMessage());
        }
    }

    @Override
    public ConnectionState getConnectionState() {
        return state;
    }

    @Override
    public synchronized ReadBatchResult readBatch(List<ReadAddress> addresses) {
        Instant started = Instant.now();
        totalReads.incrementAndGet();

        if (connection == null || !connection.isConnected()) {
            state = ConnectionState.DISCONNECTED;
            failedReads.incrementAndGet();
            return uniformErrorBatch(addresses, QualityCode.COMM_LOST, "COMM_LOST", "Modbus connection is not open", started);
        }

        state = ConnectionState.READING;
        Map<String, ReadItemResult> itemResults = new HashMap<>(addresses.size());
        List<PlannedItem> validItems = new ArrayList<>(addresses.size());

        for (ReadAddress addr : addresses) {
            try {
                ParsedAddress parsed = ModbusAddressParser.parse(addr.address(), addr.expectedType(), iecMxAsHoldingBit);
                validItems.add(new PlannedItem(addr, parsed));
            } catch (Exception e) {
                itemResults.put(addr.bindingId(), new ReadItemResult(
                    addr.bindingId(), null, addr.expectedType(), QualityCode.BAD, null, "INVALID_ADDRESS", e.getMessage()
                ));
            }
        }

        List<DataBlock> blocks = ModbusBlockPlanner.plan(validItems, maxGapWords, maxPacketWords, maxBitGap, maxBitPacket);
        long timeoutMs = config.readTimeout() != null ? config.readTimeout().toMillis() : 3000L;

        for (DataBlock block : blocks) {
            readSingleBlock(block, timeoutMs, itemResults);
            if (state == ConnectionState.DISCONNECTED) {
                break;
            }
        }

        if (state == ConnectionState.READING) {
            state = ConnectionState.CONNECTED;
        }

        List<ReadItemResult> ordered = new ArrayList<>(addresses.size());
        for (ReadAddress addr : addresses) {
            ReadItemResult r = itemResults.get(addr.bindingId());
            if (r == null) {
                r = new ReadItemResult(addr.bindingId(), null, addr.expectedType(), QualityCode.COMM_LOST, null, "COMM_LOST", "Connection lost during batch");
            }
            ordered.add(r);
        }

        Instant finished = Instant.now();
        return new ReadBatchResult(finished, ordered, Duration.between(started, finished));
    }

    private void readSingleBlock(DataBlock block, long timeoutMs, Map<String, ReadItemResult> itemResults) {
        String blockKey = "block_" + block.blockId();
        String plc4xExpr = toPlc4xBlockExpr(block);
        PlcReadRequest request;
        try {
            request = connection.readRequestBuilder()
                .addTagAddress(blockKey, plc4xExpr)
                .build();
        } catch (Exception buildEx) {
            failedReads.incrementAndGet();
            log.warn("Invalid Modbus block expression {} for dataSource={}: {}", plc4xExpr, config.dataSourceId(), buildEx.getMessage());
            fillBlockError(block, QualityCode.BAD, "INVALID_ADDRESS", buildEx.getMessage(), itemResults);
            return;
        }

        try {
            PlcReadResponse response = request.execute().get(timeoutMs, TimeUnit.MILLISECONDS);
            PlcResponseCode code = response.getResponseCode(blockKey);

            if (code != PlcResponseCode.OK) {
                failedReads.incrementAndGet();
                String codeName = code == null ? "NULL_RESPONSE" : code.name();
                fillBlockError(block, QualityCode.BAD, "PLC_" + codeName, "Modbus block read failed: " + codeName, itemResults);
                return;
            }

            lastSuccessTime = Instant.now();
            if (block.area() == Area.COIL || block.area() == Area.DISCRETE_INPUT) {
                Collection<Boolean> bits = response.getAllBooleans(blockKey);
                if (bits == null) {
                    failedReads.incrementAndGet();
                    fillBlockError(block, QualityCode.BAD, "PLC_EMPTY_RESPONSE", "Modbus coil/DI response is null", itemResults);
                    return;
                }
                Boolean[] bitArr = bits.toArray(Boolean[]::new);
                for (PlannedItem item : block.items()) {
                    int idx = item.parsed().offset() - block.startOffset();
                    Boolean val = (idx >= 0 && idx < bitArr.length) ? bitArr[idx] : null;
                    itemResults.put(item.address().bindingId(), new ReadItemResult(
                        item.address().bindingId(), val, ValueType.BOOLEAN,
                        val == null ? QualityCode.BAD : QualityCode.GOOD, null,
                        val == null ? "DECODE_OOB" : null, null
                    ));
                }
            } else {
                Collection<Integer> regValues = response.getAllIntegers(blockKey);
                if (regValues == null) {
                    failedReads.incrementAndGet();
                    fillBlockError(block, QualityCode.BAD, "PLC_EMPTY_RESPONSE", "Modbus register response is null", itemResults);
                    return;
                }
                int[] words = regValues.stream().mapToInt(Integer::intValue).toArray();
                for (PlannedItem item : block.items()) {
                    try {
                        Object decoded = ModbusRegisterCodec.decodeFromWords(words, block.startOffset(), item.parsed(), wordOrder);
                        itemResults.put(item.address().bindingId(), new ReadItemResult(
                            item.address().bindingId(), decoded, item.parsed().valueType(), QualityCode.GOOD, null, null, null
                        ));
                    } catch (Exception decodeEx) {
                        itemResults.put(item.address().bindingId(), new ReadItemResult(
                            item.address().bindingId(), null, item.parsed().valueType(), QualityCode.BAD, null, "DECODE_ERROR", decodeEx.getMessage()
                        ));
                    }
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            failedReads.incrementAndGet();
            state = ConnectionState.DISCONNECTED;
            fillBlockError(block, QualityCode.COMM_LOST, "INTERRUPTED", "Modbus read interrupted", itemResults);
        } catch (java.util.concurrent.TimeoutException te) {
            failedReads.incrementAndGet();
            state = ConnectionState.CONNECTED;
            fillBlockError(block, QualityCode.TIMEOUT, "READ_TIMEOUT", "Modbus block read timed out", itemResults);
        } catch (Exception e) {
            failedReads.incrementAndGet();
            state = ConnectionState.DISCONNECTED;
            fillBlockError(block, QualityCode.COMM_LOST, "COMM_LOST", e.getMessage(), itemResults);
        }
    }

    private static String toPlc4xBlockExpr(DataBlock block) {
        int oneBasedStart = block.startOffset() + 1;
        return switch (block.area()) {
            case HOLDING_REGISTER -> "holding-register:" + oneBasedStart + ":UINT[" + block.count() + "]";
            case INPUT_REGISTER -> "input-register:" + oneBasedStart + ":UINT[" + block.count() + "]";
            case COIL -> "coil:" + oneBasedStart + ":BOOL[" + block.count() + "]";
            case DISCRETE_INPUT -> "discrete-input:" + oneBasedStart + ":BOOL[" + block.count() + "]";
        };
    }

    private static void fillBlockError(
        DataBlock block,
        QualityCode quality,
        String code,
        String msg,
        Map<String, ReadItemResult> itemResults
    ) {
        for (PlannedItem item : block.items()) {
            itemResults.put(item.address().bindingId(), new ReadItemResult(
                item.address().bindingId(), null, item.address().expectedType(), quality, null, code, msg
            ));
        }
    }

    @Override
    public DriverDiagnostics diagnostics() {
        return new DriverDiagnostics(state, lastSuccessTime, totalReads.get(), failedReads.get(),
            Map.of("driver", DRIVER_ID, "maxGapWords", maxGapWords, "maxPacketWords", maxPacketWords));
    }

    @Override
    public synchronized void disconnect() {
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
            } finally {
                connection = null;
            }
        }
        state = ConnectionState.IDLE;
    }

    private static int intProp(Map<String, Object> props, String key, int defaultVal) {
        Object val = props.get(key);
        return val == null ? defaultVal : Integer.parseInt(String.valueOf(val));
    }

    private static ReadBatchResult uniformErrorBatch(
        List<ReadAddress> addresses,
        QualityCode quality,
        String errorCode,
        String errorMessage,
        Instant started
    ) {
        List<ReadItemResult> items = addresses.stream()
            .map(a -> new ReadItemResult(a.bindingId(), null, a.expectedType(), quality, null, errorCode, errorMessage))
            .toList();
        Instant now = Instant.now();
        return new ReadBatchResult(now, items, Duration.between(started, now));
    }
}
