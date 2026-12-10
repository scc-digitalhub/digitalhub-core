package it.smartcommunitylabdhub.commons.infrastructure;

import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import it.smartcommunitylabdhub.commons.models.specs.SpecDTO;
import it.smartcommunitylabdhub.commons.models.status.StatusDTO;
import jakarta.annotation.Nullable;
import java.util.List;

public interface EffectRegistry<D extends BaseDTO & SpecDTO & StatusDTO> {
    /**
     * Ordered effects for the given stage, whatever kinds they serve
     */
    List<Effect<D>> getEffects(String stage);

    /**
     * Ordered effects for the given stage serving the given kind (declared for it or for any kind)
     */
    default List<Effect<D>> getEffects(String stage, @Nullable String kind) {
        return getEffects(stage);
    }
}
