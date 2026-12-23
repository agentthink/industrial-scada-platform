package com.industrial.driver.s7;

import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.ValueType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class S7AddressParserTest {

    @Test
    void shouldTranslateStandardBlockAndIecAddresses() {
        assertEquals("%DB1.DBX0.0:BOOL", S7AddressParser.toPlc4xTag("DB1.DBX0.0", ValueType.BOOLEAN));
        assertEquals("%DB1.DBD4:REAL", S7AddressParser.toPlc4xTag("DB1.DBD4", ValueType.FLOAT32));
        assertEquals("%M0.0:BOOL", S7AddressParser.toPlc4xTag("M0.0", ValueType.BOOLEAN));
        assertEquals("%MW100:INT", S7AddressParser.toPlc4xTag("%MW100", ValueType.INT16));
    }

    @Test
    void shouldRejectBlankAddress() {
        assertThrows(PlatformException.class, () -> S7AddressParser.toPlc4xTag("  ", ValueType.INT16));
    }
}
