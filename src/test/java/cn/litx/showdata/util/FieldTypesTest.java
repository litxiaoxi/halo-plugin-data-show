package cn.litx.showdata.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FieldTypesTest {

    @Test
    void listImageAlwaysMeansImageItems() {
        assertEquals("image", FieldTypes.itemTypeOf("list_image", null));
        assertEquals("image", FieldTypes.itemTypeOf("list_image", "text"));
    }

    @Test
    void plainListDefaultsToText() {
        assertEquals("text", FieldTypes.itemTypeOf("list", null));
        assertEquals("text", FieldTypes.itemTypeOf("list", ""));
        assertEquals("text", FieldTypes.itemTypeOf("list", "unknown"));
    }

    @Test
    void explicitItemTypeWins() {
        assertEquals("number", FieldTypes.itemTypeOf("list", "number"));
        assertEquals("select", FieldTypes.itemTypeOf("list", "select"));
    }

    @Test
    void nonListTypesHaveNoItemType() {
        assertNull(FieldTypes.itemTypeOf("text", "number"));
        assertNull(FieldTypes.itemTypeOf(null, "text"));
    }

    @Test
    void itemTypeWhitelistExcludesTextareaReferenceAndList() {
        FieldTypes.LIST_ITEM_TYPES.forEach(type ->
            assertTrue(FieldTypes.supportsItemType(type), type));
        assertFalse(FieldTypes.supportsItemType("textarea"));
        assertFalse(FieldTypes.supportsItemType("reference"));
        assertFalse(FieldTypes.supportsItemType("list"));
        assertFalse(FieldTypes.supportsItemType(null));
    }

    @Test
    void recognizesLegacyAndCurrentListTypes() {
        assertTrue(FieldTypes.isListType("list"));
        assertTrue(FieldTypes.isListType("list_image"));
        assertFalse(FieldTypes.isListType("reference"));
        assertFalse(FieldTypes.isListType(null));
    }
}