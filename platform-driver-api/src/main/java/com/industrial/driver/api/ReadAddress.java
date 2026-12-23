package com.industrial.driver.api;

import com.industrial.common.model.ValueType;
import java.util.Map;

/**
 * 单个待读取的物理协议地址。
 */
public record ReadAddress(
    String bindingId,
    String address,
    ValueType expectedType,
    Map<String, Object> options
) {}
