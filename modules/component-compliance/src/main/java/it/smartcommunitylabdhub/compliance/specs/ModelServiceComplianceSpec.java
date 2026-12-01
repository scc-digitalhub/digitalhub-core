package it.smartcommunitylabdhub.compliance.specs;

import it.smartcommunitylabdhub.commons.annotations.common.SpecType;
import it.smartcommunitylabdhub.extensions.annotations.ExtensionType;
import it.smartcommunitylabdhub.extensions.model.Extension;
import it.smartcommunitylabdhub.functions.Function;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@NoArgsConstructor
@Getter
@Setter
@SpecType(kind = "modelservice-compliance", entity = Extension.class)
@ExtensionType(appliesTo = { Function.class })
public class ModelServiceComplianceSpec extends BaseComplianceSpec {}
