package uk.co.matchboard.app.exception;

public class InvalidConfigException extends Exception implements ValidationException {

    public InvalidConfigException(String message) {
        super(message);
    }
}
