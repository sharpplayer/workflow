package uk.co.matchboard.app.model.session;

import java.util.List;

public record SessionView(String user, List<String> roles, int workstation) {

}
