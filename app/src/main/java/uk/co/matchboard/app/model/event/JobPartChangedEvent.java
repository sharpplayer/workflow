package uk.co.matchboard.app.model.event;

public record JobPartChangedEvent(
        String type,
        int jobId,
        int jobPartId,
        Integer activePhaseId,
        int status
) {
}
