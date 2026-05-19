package uk.co.matchboard.app.service;

import uk.co.matchboard.app.functional.Result;
import uk.co.matchboard.app.model.config.ConfigResponse;
import uk.co.matchboard.app.model.config.CreateCarrier;
import uk.co.matchboard.app.model.config.KeyValuePair;
import uk.co.matchboard.app.model.product.Machine;

public interface AuxiliaryService {

    Result<ConfigResponse> getCustomers();

    Result<ConfigResponse> getCarriers();

    Result<ConfigResponse> getMachines();

    Result<Machine> updateMachine(int id, Machine machine);

    Result<KeyValuePair> createCarrier(CreateCarrier carrier);
}
