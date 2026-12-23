package com.industrial.driver.api;

import com.industrial.common.model.ValueType;
import java.util.Set;

/**
 * 协议驱动能力声明。
 */
public record DriverDescriptor(
    String driverId,
    String displayName,
    String version,
    Set<String> supportedProtocols,
    Set<ValueType> supportedTypes,
    boolean batchReadSupported,
    boolean writeSupported,
    boolean sourceTimestampSupported
) {}
