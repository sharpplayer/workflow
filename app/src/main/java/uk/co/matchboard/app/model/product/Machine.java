package uk.co.matchboard.app.model.product;

public record Machine(int id, String name, String group, int thicknessSetup, int edgeSetup, int pitchSetup,
                      int profileSetup, int majorProfileSetup) {

}
