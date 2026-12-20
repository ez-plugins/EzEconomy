package com.skyblockexp.ezeconomy.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Regression: the history GUI showed "&a250.00 $&r" because ampersand colour codes were not stripped. */
class HistoryActionTest {
    @Test
    void plain_removesAmpersandColourCodes() {
        assertEquals("250.00 $", HistoryAction.plain("&a250.00 $&r"));
    }

    @Test
    void plain_removesSectionColourCodes() {
        assertEquals("12.50 EUR", HistoryAction.plain("\u00a7c12.50 EUR\u00a7r"));
    }

    @Test
    void plain_keepsTextWithoutCodes() {
        assertEquals("5", HistoryAction.plain("5"));
    }
}
