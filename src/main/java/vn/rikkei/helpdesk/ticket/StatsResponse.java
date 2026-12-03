package vn.rikkei.helpdesk.ticket;

import java.util.Map;

/** Thống kê yêu cầu hỗ trợ. */
public record StatsResponse(long total, Map<String, Long> byStatus, Map<String, Long> byPriority) {
}
