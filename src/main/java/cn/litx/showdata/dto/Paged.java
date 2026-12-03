package cn.litx.showdata.dto;

import java.util.List;

/**
 * One page returned by the record service.
 */
public record Paged<T>(List<T> items, long total, int limit, int offset) {
}