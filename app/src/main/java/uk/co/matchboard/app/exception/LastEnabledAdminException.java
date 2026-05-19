package uk.co.matchboard.app.exception;

public class LastEnabledAdminException extends Exception implements ValidationException {

    public LastEnabledAdminException() {
        super("At least one enabled admin user is required.");
    }
}
