package cn.litx.showdata.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

class SortsTest {

    @Test
    void defaultIsAscendingWeightWithStableTieBreak() {
        var sort = Sorts.publicSort(true, null, null);
        var weight = sort.getOrderFor("spec.weight");
        assertNotNull(weight);
        assertTrue(weight.isAscending());
        var tieBreak = sort.getOrderFor("metadata.creationTimestamp");
        assertNotNull(tieBreak);
        assertTrue(tieBreak.isAscending());
    }

    @Test
    void descRequestIsMappedToIndexName() {
        var sort = Sorts.publicSort(true, "weight.desc", "weight.asc");
        var weight = sort.getOrderFor("spec.weight");
        assertNotNull(weight);
        assertTrue(weight.isDescending());
    }

    @Test
    void allowSortFalseIgnoresRequestAndUsesDefault() {
        var sort = Sorts.publicSort(false, "weight.desc", "weight.asc");
        var weight = sort.getOrderFor("spec.weight");
        assertNotNull(weight);
        assertTrue(weight.isAscending());
    }

    @Test
    void unknownSortValueFallsBackToAscending() {
        var sort = Sorts.publicSort(true, "title.asc", null);
        var weight = sort.getOrderFor("spec.weight");
        assertNotNull(weight);
        assertTrue(weight.isAscending());
        assertEquals("spec.weight", weight.getProperty());
    }
}