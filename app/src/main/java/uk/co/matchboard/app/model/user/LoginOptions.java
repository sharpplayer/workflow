package uk.co.matchboard.app.model.user;

import java.util.List;

public record LoginOptions(List<String> options, List<String> roles, boolean loggedInOnDevice) {

}
