package it.smartcommunitylabdhub.authorization;

import static org.assertj.core.api.Assertions.assertThat;

import it.smartcommunitylabdhub.authorization.utils.ScopeUtils;
import java.util.List;
import org.junit.jupiter.api.Test;

public class ScopeUtilsTests {

    @Test
    public void base() {
        assertThat(ScopeUtils.base("api")).isEqualTo("api");
        assertThat(ScopeUtils.base("api:read")).isEqualTo("api");
        assertThat(ScopeUtils.base("project:foo")).isEqualTo("project");
        assertThat(ScopeUtils.base("a:b:c")).isEqualTo("a");
    }

    @Test
    public void isDerived() {
        assertThat(ScopeUtils.isDerived("api")).isFalse();
        assertThat(ScopeUtils.isDerived("api:read")).isTrue();
        assertThat(ScopeUtils.isDerived("project:foo")).isTrue();
    }

    @Test
    public void baseCoversItselfAndDerived() {
        assertThat(ScopeUtils.covers("api", "api")).isTrue();
        assertThat(ScopeUtils.covers("api", "api:read")).isTrue();
        assertThat(ScopeUtils.covers("api", "api:write")).isTrue();
        assertThat(ScopeUtils.covers("project", "project:foo")).isTrue();
        assertThat(ScopeUtils.covers("mcp", "mcp:write:x")).isTrue();
    }

    @Test
    public void derivedNeverCoversBase() {
        assertThat(ScopeUtils.covers("api:read", "api")).isFalse();
        assertThat(ScopeUtils.covers("api:write", "api")).isFalse();
        assertThat(ScopeUtils.covers("project:foo", "project")).isFalse();
    }

    @Test
    public void prefixIsOnSeparatorOnly() {
        assertThat(ScopeUtils.covers("api", "apis")).isFalse();
        assertThat(ScopeUtils.covers("api", "api-read")).isFalse();
        assertThat(ScopeUtils.covers("project:foo", "project:foobar")).isFalse();
    }

    @Test
    public void siblingsDoNotCover() {
        assertThat(ScopeUtils.covers("project:foo", "project:bar")).isFalse();
        assertThat(ScopeUtils.covers("api", "mcp")).isFalse();
        assertThat(ScopeUtils.covers("api:read", "mcp:read")).isFalse();
    }

    @Test
    public void writeImpliesRead() {
        assertThat(ScopeUtils.covers("api:write", "api:write")).isTrue();
        assertThat(ScopeUtils.covers("api:write", "api:read")).isTrue();
        assertThat(ScopeUtils.covers("api:write", "api:read:x")).isTrue();
        assertThat(ScopeUtils.covers("mcp:write", "api:read")).isFalse();
    }

    @Test
    public void readNeverCoversWrite() {
        assertThat(ScopeUtils.covers("api:read", "api:read")).isTrue();
        assertThat(ScopeUtils.covers("api:read", "api:write")).isFalse();
    }

    @Test
    public void blankNeverCovers() {
        assertThat(ScopeUtils.covers((String) null, "api")).isFalse();
        assertThat(ScopeUtils.covers("api", null)).isFalse();
        assertThat(ScopeUtils.covers("", "api")).isFalse();
        assertThat(ScopeUtils.covers("api", "")).isFalse();
    }

    @Test
    public void anyGrantedCovers() {
        assertThat(ScopeUtils.covers(List.of("openid", "api:read"), "api:read")).isTrue();
        assertThat(ScopeUtils.covers(List.of("openid", "api:read"), "api:write")).isFalse();
        assertThat(ScopeUtils.covers(List.of("openid", "api"), "api:write")).isTrue();
        assertThat(ScopeUtils.covers(List.of(), "api")).isFalse();
        assertThat(ScopeUtils.covers((List<String>) null, "api")).isFalse();
    }
}
