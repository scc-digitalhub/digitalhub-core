/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package it.smartcommunitylabdhub.mcp.docs;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.lang.Nullable;

/**
 * The platform docs built into this jar: the pages of an OKF bundle (the {@code knowledge/} folder of the docs
 * repository, for {@code docs.version}), their sections and a full text index of the sections. Empty when the jar
 * was built without docs.
 */
@Slf4j
public final class Docs {

    public static final String UNKNOWN_VERSION = "unknown";
    //results: a few sections per page, so that one page whose title matches does not fill them all
    static final int PER_PAGE = 2;
    //deprecated pages rank below current ones
    static final float DEPRECATED_FACTOR = 0.5f;
    private static final int CANDIDATES = 200;

    private final String version;
    //by id, sorted
    private final Map<String, DocsPage> pages;
    private final Map<String, Located> sections = new HashMap<>();
    private final SortedSet<String> types = new TreeSet<>();
    @Nullable
    private final DocsIndex index;

    /**
     * A section with its page
     */
    public record Located(DocsPage page, DocsSection section) {}

    private record Ranked(Located located, float score) {}

    private Docs(String version, Collection<DocsPage> pages) {
        this.version = version;
        Map<String, DocsPage> byId = new TreeMap<>();
        for (DocsPage page : pages) {
            byId.put(page.id(), page);
            types.add(page.type());
            for (DocsSection section : page.sections()) {
                //the text before the first heading has the page id: the page is served for it
                if (section.anchor() != null) {
                    sections.put(section.id(), new Located(page, section));
                }
            }
        }
        this.pages = Collections.unmodifiableMap(byId);
        this.index = byId.isEmpty() ? null : new DocsIndex(byId.values());
    }

    /**
     * The docs of the files under a location of the classpath
     *
     * @param root location of the bundle, ex. {@code classpath*:mcp/docs/knowledge/}
     * @param versionFile properties with the docs {@code version}
     */
    public static Docs load(ResourcePatternResolver resolver, String root, String versionFile) throws IOException {
        //the path of a file within the bundle: after the root folder in its url
        String marker = root.substring(root.indexOf(':') + 1);
        Map<String, String> files = new TreeMap<>();
        for (Resource resource : resolver.getResources(root + "**/*.md")) {
            String url = resource.getURL().toString();
            int at = url.lastIndexOf(marker);
            if (at < 0) {
                continue;
            }
            String path = url.substring(at + marker.length());
            try (InputStream in = resource.getInputStream()) {
                //first on the classpath wins
                files.putIfAbsent(path, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        String version = UNKNOWN_VERSION;
        Resource props = resolver.getResource(versionFile);
        if (props.exists()) {
            try (InputStream in = props.getInputStream()) {
                Properties p = new Properties();
                p.load(in);
                version = p.getProperty("version", UNKNOWN_VERSION);
            }
        }

        return of(version, files);
    }

    /**
     * The docs of a set of files (path within the bundle to content): pages are the files with a {@code type},
     * reserved files (index.md, log.md) are skipped
     */
    public static Docs of(String version, Map<String, String> files) {
        List<DocsPage> pages = new ArrayList<>();
        int reserved = 0;
        int untyped = 0;
        int invalid = 0;
        for (Map.Entry<String, String> file : files.entrySet()) {
            if (DocsParser.reserved(file.getKey())) {
                reserved++;
                continue;
            }
            try {
                DocsPage page = DocsParser.parse(file.getKey(), file.getValue());
                if (page == null) {
                    untyped++;
                    log.debug("docs file {} has no type: skipped", file.getKey());
                } else {
                    pages.add(page);
                }
            } catch (IllegalArgumentException e) {
                invalid++;
                log.warn("docs file {} skipped: {}", file.getKey(), e.getMessage());
            }
        }

        Docs docs = new Docs(version, pages);
        if (files.isEmpty()) {
            log.info("mcp docs: none in this build, docs tools not registered");
        } else {
            log.info(
                "mcp docs {}: {} pages, {} sections; skipped {} reserved, {} without type, {} invalid",
                version,
                pages.size(),
                pages.stream().mapToInt(p -> p.sections().size()).sum(),
                reserved,
                untyped,
                invalid
            );
        }
        return docs;
    }

    public boolean present() {
        return !pages.isEmpty();
    }

    public String version() {
        return version;
    }

    public Collection<DocsPage> pages() {
        return pages.values();
    }

    public SortedSet<String> types() {
        return Collections.unmodifiableSortedSet(types);
    }

    @Nullable
    public DocsPage page(String id) {
        return pages.get(id);
    }

    /**
     * A section by {@code <page id>#<anchor>}
     */
    @Nullable
    public Located section(String id) {
        return sections.get(id);
    }

    /**
     * Whether a plain text query has terms to search (not only stop words or punctuation)
     */
    public boolean searchable(String query) {
        return index != null && !index.terms(query).isEmpty();
    }

    /**
     * The best sections for a plain text query, best first; none when it has no terms to search
     */
    public List<Located> search(String query, @Nullable String type, int limit) {
        List<String> terms = index != null ? index.terms(query) : List.of();
        if (terms.isEmpty()) {
            return List.of();
        }
        List<Ranked> ranked = new ArrayList<>();
        for (DocsIndex.Hit hit : index.search(terms, type, CANDIDATES)) {
            Located located = sections.get(hit.id());
            if (located == null) {
                //the text before the first heading: the page
                DocsPage page = pages.get(hit.id());
                located = new Located(page, page.sections().get(0));
            }
            boolean deprecated = DocsPage.DEPRECATED.equals(located.page().status());
            ranked.add(new Ranked(located, deprecated ? hit.score() * DEPRECATED_FACTOR : hit.score()));
        }
        ranked.sort(Comparator.comparingDouble(Ranked::score).reversed());

        List<Located> hits = new ArrayList<>();
        Map<String, Integer> perPage = new HashMap<>();
        for (Ranked r : ranked) {
            if (hits.size() >= limit) {
                break;
            }
            if (perPage.merge(r.located().page().id(), 1, Integer::sum) <= PER_PAGE) {
                hits.add(r.located());
            }
        }
        return hits;
    }
}
