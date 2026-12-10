package it.smartcommunitylabdhub.commons.infrastructure;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.specs.Spec;
import it.smartcommunitylabdhub.commons.models.specs.SpecDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import jakarta.annotation.Nullable;
import java.util.List;

public interface ProcessorRegistry<D extends BaseDTO & SpecDTO & StatusDTO, Z extends Spec> {
    /**
     * Ordered processors for the given stage, whatever kinds they serve
     */
    List<Processor<D, ? extends Z>> getProcessors(String stage);

    /**
     * Ordered processors for the given stage serving the given kind (declared for it or for any kind)
     */
    default List<Processor<D, ? extends Z>> getProcessors(String stage, @Nullable String kind) {
        return getProcessors(stage);
    }
}
