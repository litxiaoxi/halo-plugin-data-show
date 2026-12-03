package cn.litx.showdata.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NamesTest {

    @Test
    void typeNameUsesSlug() {
        assertEquals("type-video", Names.typeName("video"));
    }

    @Test
    void endpointNameIsLowercaseBecauseMetadataNamesAreRfc1123() {
        assertEquals("ep-showvideos", Names.endpointName("showVideos"));
    }

    @Test
    void recordNameHasStablePrefixAndEightRandomHexChars() {
        var name = Names.recordName();
        assertTrue(name.matches("rec-[0-9a-f]{8}"));
    }
}