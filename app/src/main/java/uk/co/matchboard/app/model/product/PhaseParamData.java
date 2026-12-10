package uk.co.matchboard.app.model.product;

public record PhaseParamData(int phaseParamId, String paramName, String paramConfig, int input,
                             String evaluation, Integer clonedFromPhaseParamId) {

}
