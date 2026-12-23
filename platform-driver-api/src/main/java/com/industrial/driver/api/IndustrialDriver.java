package com.industrial.driver.api;

import java.util.List;

/**
 * 工业协议驱动统一 SPI。
 * 实现类严禁持有业务层 Tag 对象，严禁直接写入数据库、Redis、报警表或 WebSocket。
 */
public interface IndustrialDriver extends AutoCloseable {

    DriverDescriptor descriptor();

    void initialize(DriverConfig config);

    ConnectionResult connect();

    ConnectionState getConnectionState();

    /**
     * 批量读取点位。实现必须返回每个请求地址对应的结果；单点失败不得导致整批结果丢失。
     */
    ReadBatchResult readBatch(List<ReadAddress> addresses);

    default WriteResult write(WriteAddress address, TypedValue value) {
        return WriteResult.unsupported("Driver does not support write");
    }

    default DriverDiagnostics diagnostics() {
        return DriverDiagnostics.empty();
    }

    void disconnect();

    @Override
    default void close() {
        disconnect();
    }
}
