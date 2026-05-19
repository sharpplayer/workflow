package uk.co.matchboard.app.model.session;

import java.time.Instant;
import java.util.List;

public record Session(String userId, Instant expiration, List<String> roles, boolean passwordReset, int workstation) {

    public SessionView getView() {
        return new SessionView(userId, roles, workstation);
    }
}
