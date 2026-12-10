package uk.co.matchboard.app.model.product;

import java.util.List;

public record CreatePhase(String description, List<PhaseParamData> params, int usage,
                          List<Integer> machineIds, Integer clonedFromPhaseId) {

}
