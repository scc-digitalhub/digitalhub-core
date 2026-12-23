package it.smartcommunitylabdhub.authorization.controllers;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

public class RedirectUriMatchTests {

    private static final List<String> DEFAULTS = List.of(
        "http://localhost:*",
        "http://127.0.0.1:*",
        "http://[::1]:*",
        "https://core.example/console/auth-callback"
    );

    @Test
    public void exactMatch() {
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "https://core.example/console/auth-callback")).isTrue();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "https://core.example/other")).isFalse();
    }

    @Test
    public void wildcardHostAnyPortAndPath() {
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://localhost:4000/callback")).isTrue();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://LOCALHOST/")).isTrue();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://127.0.0.1:33418/")).isTrue();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://[::1]:33418/")).isTrue();
    }

    @Test
    public void notMatching() {
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "https://vscode.dev/redirect")).isFalse();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "https://localhost:4000/callback")).isFalse();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://127.0.0.2:33418/")).isFalse();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://127.0.0.1.evil.example:33418/")).isFalse();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "http://localhost.evil.example/")).isFalse();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "not a uri")).isFalse();
        assertThat(AuthorizationEndpoint.matches(DEFAULTS, "urn:no-host")).isFalse();
    }

    @Test
    public void onlyListedHosts() {
        assertThat(AuthorizationEndpoint.matches(List.of("http://localhost:*"), "http://127.0.0.1:33418/")).isFalse();
    }
}
