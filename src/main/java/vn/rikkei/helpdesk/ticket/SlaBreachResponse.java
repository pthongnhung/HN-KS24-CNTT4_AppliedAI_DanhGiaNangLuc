package vn.rikkei.helpdesk.ticket;

import java.time.LocalDateTime;

/** Một yêu cầu trễ SLA. */
public record SlaBreachResponse(Long id, String subject, String priority, String status,
                                LocalDateTime createdAt, long hoursOpen, int slaHours) {
}
