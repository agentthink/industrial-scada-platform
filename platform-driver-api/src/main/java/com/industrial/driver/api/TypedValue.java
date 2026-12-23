package com.industrial.driver.api;

import com.industrial.common.model.ValueType;

public record TypedValue(ValueType valueType, Object value) {}
