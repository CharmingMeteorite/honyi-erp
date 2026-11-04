package com.haucheng.erp.utils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BusinessTimeTest {
    @Test
    void usesShanghaiTimeEvenWhenJvmDefaultIsUtc() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            LocalDateTime before = LocalDateTime.now(BusinessTime.ZONE);
            LocalDateTime actual = BusinessTime.now();
            LocalDateTime after = LocalDateTime.now(BusinessTime.ZONE);

            assertFalse(actual.isBefore(before));
            assertFalse(actual.isAfter(after));
            assertEquals(LocalDate.now(BusinessTime.ZONE), BusinessTime.today());
        } finally {
            TimeZone.setDefault(original);
        }
    }
}
