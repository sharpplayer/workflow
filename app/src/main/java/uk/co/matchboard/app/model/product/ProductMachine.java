package uk.co.matchboard.app.model.product;

public record ProductMachine(int id, String name, int stepNumber, int machineOption,
                             int secondsPerUnit, int setupPerPack) {

    public boolean equalsWithoutId(ProductMachine other) {
        if (this == other) {
            return true;
        }
        if (other == null) {
            return false;
        }

        return this.stepNumber == other.stepNumber
                && this.machineOption == other.machineOption
                && this.secondsPerUnit == other.secondsPerUnit
                && this.setupPerPack == other.setupPerPack
                && java.util.Objects.equals(this.name, other.name);
    }
}
