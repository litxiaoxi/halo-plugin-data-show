package cn.litx.showdata.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

class FieldValuesTest {

    @Test
    void blankValuesAreLegal() {
        assertNull(FieldValues.check("number", null, null));
        assertNull(FieldValues.check("number", "", null));
        assertNull(FieldValues.check("date", "  ", null));
    }

    @Test
    void checksNumbers() {
        assertNull(FieldValues.check("number", "1.5", null));
        assertNull(FieldValues.check("number", "-3e2", null));
        assertEquals("必须是数字", FieldValues.check("number", "abc", null));
    }

    @Test
    void checksDates() {
        assertNull(FieldValues.check("date", "2024-02-29", null));
        assertEquals("必须是合法日期（yyyy-MM-dd）",
            FieldValues.check("date", "2024-02-30", null));
    }

    @Test
    void checksBooleansCaseInsensitively() {
        assertNull(FieldValues.check("boolean", "TRUE", null));
        assertNull(FieldValues.check("boolean", "false", null));
        assertEquals("必须是 true 或 false",
            FieldValues.check("boolean", "yes", null));
    }

    @Test
    void checksSelectMembership() {
        var options = List.of("a", "b");
        assertNull(FieldValues.check("select", "a", options));
        assertEquals("必须是 options 中的值",
            FieldValues.check("select", "c", options));
        // Empty options mean "no constraint", matching the existing scalar rule.
        assertNull(FieldValues.check("select", "anything", List.of()));
        assertNull(FieldValues.check("select", "anything", null));
    }

    @Test
    void otherTypesHaveNoFormatConstraint() {
        assertNull(FieldValues.check("text", "anything", null));
        assertNull(FieldValues.check("url", "not a url", null));
        assertNull(FieldValues.check("image", "photo.jpg", null));
        assertNull(FieldValues.check("color", "not-a-color", null));
    }
}