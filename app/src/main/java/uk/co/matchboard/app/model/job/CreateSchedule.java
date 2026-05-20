package uk.co.matchboard.app.model.job;

import java.util.List;

public record CreateSchedule(List<CreateScheduledJobPart> jobParts, String delayReason,
                             String delayUser) {

}
