package vn.rikkei.helpdesk.ticket;

import java.util.Map;

public record TicketStats(long total, Map<String, Long> byStatus, Map<String, Long> byPriority) {
}
