package uk.co.matchboard.app.model.event;

import java.time.LocalDate;
import java.util.List;

public record ScheduleChangedEvent(
        String type,
        Integer jobId,
        Integer jobPartId,
        LocalDate scheduledDate,
        List<Integer> machineIds,
        List<String> roles,
        boolean affectsActivity
) {

    public static ScheduleChangedEvent all() {
        return new ScheduleChangedEvent(
                "SCHEDULE_CHANGED",
                null,
                null,
                null,
                List.of(),
                List.of(),
                true
        );
    }
}
