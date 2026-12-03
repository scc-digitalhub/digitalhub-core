/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.runtime.tvm.config;

import it.smartcommunitylabdhub.runtime.tvm.specs.compile.TvmTargetValidator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.springframework.util.StringUtils;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@ToString
public class TvmProperties {

    private Optional<Integer> userId = Optional.empty();
    private Optional<Integer> groupId = Optional.empty();
    private String homeDir;
    private String volumeSize;

    // Source format -> builder image.
    private Map<String, String> builders;

    private String compiler;
    private String compilerCuda;
    private String serve;
    private String serveCuda;

    private String entrypoint;
    private Map<String, String> builderScripts;

    private Map<String, Target> targets = new LinkedHashMap<>();

    public Target target(String name) {
        String key = StringUtils.hasText(name) ? name.trim().toLowerCase(Locale.ROOT) : "auto";
        Target target = targets.get(key);
        if (target == null) {
            target = targets.values().stream().filter(value -> value.aliases().contains(key)).findFirst()
                    .orElse(null);
        }
        if (target == null || !StringUtils.hasText(target.target())) {
            throw new IllegalArgumentException("Unknown or unconfigured target_architecture: " + key);
        }
        return target;
    }

    public record Target(
            String label,
            String target,
            Linker linker,
            String compilerArchitecture,
            List<String> aliases) {

        public Target {
            TvmTargetValidator.parse(target);
            linker = linker == null ? new Linker(null, List.of()) : linker;
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }

        public String getLabel() {
            return label;
        }

        public String getTarget() {
            return target;
        }

        public Linker getLinker() {
            return linker;
        }

        public String getCompilerArchitecture() {
            return compilerArchitecture;
        }

        public List<String> getAliases() {
            return aliases;
        }
    }

    public record Linker(String command, List<String> options) {
        public Linker {
            options = options == null ? List.of() : List.copyOf(options);
        }

        public String getCommand() {
            return command;
        }

        public List<String> getOptions() {
            return options;
        }
    }
}
