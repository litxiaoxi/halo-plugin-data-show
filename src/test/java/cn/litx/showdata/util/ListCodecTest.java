package cn.litx.showdata.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ListCodecTest {

    @Test
    void decodesPipeSeparatedValues() {
        assertEquals(List.of("江滩", "日落", "武汉"),
            ListCodec.decode("江滩|日落|武汉", "|"));
    }

    @Test
    void ignoresBlankItemsAndTrims() {
        assertEquals(List.of("a", "b"),
            ListCodec.decode(" a || b | ", "|"));
    }

    @Test
    void usesDefaultSeparatorWhenBlank() {
        assertEquals(List.of("a", "b"), ListCodec.decode("a|b", ""));
    }

    @Test
    void supportsCustomSeparator() {
        assertEquals(List.of("犯罪", "剧情"),
            ListCodec.decode("犯罪, 剧情", ","));
    }

    @Test
    void emptyAndNullDecodeToEmptyList() {
        assertTrue(ListCodec.decode(null, "|").isEmpty());
        assertTrue(ListCodec.decode("", "|").isEmpty());
        assertTrue(ListCodec.decode("  ", "|").isEmpty());
    }

    @Test
    void encodeRoundTrips() {
        var encoded = ListCodec.encode(List.of("江滩", "日落", "武汉"), "|");
        assertEquals("江滩|日落|武汉", encoded);
        assertEquals(List.of("江滩", "日落", "武汉"), ListCodec.decode(encoded, "|"));
    }

    @Test
    void encodesEmptyCollectionToEmptyString() {
        assertEquals("", ListCodec.encode(List.of(), "|"));
        assertEquals("", ListCodec.encode(null, "|"));
    }

    @Test
    void decodeTypedConvertsNumberItems() {
        assertEquals(List.of(new BigDecimal("1"), new BigDecimal("2.5")),
            ListCodec.decodeTyped("1|2.5", "|", "number"));
    }

    @Test
    void decodeTypedConvertsBooleanItems() {
        assertEquals(List.of(Boolean.TRUE, Boolean.FALSE),
            ListCodec.decodeTyped("true|FALSE", "|", "boolean"));
    }

    @Test
    void decodeTypedKeepsOtherItemTypesAsStrings() {
        assertEquals(List.of("a", "b"), ListCodec.decodeTyped("a|b", "|", "text"));
        assertEquals(List.of("2024-01-01"), ListCodec.decodeTyped("2024-01-01", "|", "date"));
    }

    @Test
    void decodeTypedFallsBackToStringForMalformedValues() {
        assertEquals(List.of(new BigDecimal("1"), "x"),
            ListCodec.decodeTyped("1|x", "|", "number"));
        assertEquals(List.of(Boolean.TRUE, "yes"),
            ListCodec.decodeTyped("true|yes", "|", "boolean"));
    }
}