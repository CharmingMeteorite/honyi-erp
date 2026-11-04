package com.haucheng.erp.utils;

import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BusinessCodeGeneratorTest {
    @Test
    void generatesReadableCodeFromPrimaryKey() {
        assertEquals("WL000027", BusinessCodeGenerator.unique("WL", 27L, ignored -> false));
    }

    @Test
    void addsSuffixWhenPreferredCodeAlreadyExists() {
        Set<String> existing = Set.of("CK000008", "CK000008-2");
        assertEquals("CK000008-3", BusinessCodeGenerator.unique("CK", 8L, existing::contains));
    }

    @Test
    void temporaryCodeIsUniqueAndWithinColumnLimit() {
        String first = BusinessCodeGenerator.temporary("PR");
        String second = BusinessCodeGenerator.temporary("PR");
        assertNotEquals(first, second);
        assertTrue(first.matches("TMP-PR-[0-9A-F]{32}"));
        assertTrue(first.length() <= 64);
    }

    @Test
    void rejectsMissingPrimaryKey() {
        assertThrows(IllegalArgumentException.class,
                () -> BusinessCodeGenerator.unique("BM", null, ignored -> false));
    }
}
