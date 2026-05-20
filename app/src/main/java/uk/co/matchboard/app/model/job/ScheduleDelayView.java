package uk.co.matchboard.app.model.job;

import java.time.OffsetDateTime;

public record ScheduleDelayView(
        OffsetDateTime delayedAt,
        int machineId,
        String machine,
        String reason,
        OffsetDateTime oldPlannedStartAt,
        OffsetDateTime newPlannedStartAt
) {
}
