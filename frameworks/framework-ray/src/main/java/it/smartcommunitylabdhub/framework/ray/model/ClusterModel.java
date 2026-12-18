package it.smartcommunitylabdhub.framework.ray.model;

import it.smartcommunitylabdhub.framework.k8s.objects.CoreServiceType;
import java.io.Serializable;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@ToString
@Builder
public class ClusterModel implements Serializable {

    private String version;

    private CoreServiceType headServiceType;

    private PodModel headSpec;
    private List<WorkerGroupModel> workerGroups;
}
