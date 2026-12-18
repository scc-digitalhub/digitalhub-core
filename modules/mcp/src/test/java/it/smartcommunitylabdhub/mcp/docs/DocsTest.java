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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Ingestion of an OKF bundle (fixture under docs-fixture/knowledge)
 */
class DocsTest {

    private static Docs docs;

    @BeforeAll
    static void load() throws Exception {
        docs = Docs.load(
            new PathMatchingResourcePatternResolver(),
            "classpath*:docs-fixture/knowledge/",
            "classpath:docs-fixture/docs.properties"
        );
    }

    @Test
    void pagesAreTheTypedFilesOnly() {
        //index.md and log.md are reserved, notes/draft.md has no type
        assertThat(docs.pages()).extracting(DocsPage::id).containsExactly(
            "entities/model",
            "runtimes/kubeai",
            "runtimes/vllmserve"
        );
        assertThat(docs.types()).containsExactly("entity", "runtime");
        assertThat(docs.version()).isEqualTo("test");
    }

    @Test
    void frontMatterFields() {
        DocsPage model = docs.page("entities/model");
        assertThat(model.type()).isEqualTo("entity");
        assertThat(model.title()).isEqualTo("Model Entity");
        assertThat(model.description()).isEqualTo("Models, versioned trained models.");
        assertThat(model.tags()).containsExactly("reference", "model");
        assertThat(model.status()).isNull();
        assertThat(model.markdown()).startsWith("A model is a trained model.").doesNotContain("generated:");

        assertThat(docs.page("runtimes/kubeai").unstable()).isEqualTo("deprecated");
    }

    @Test
    void sectionsWithMkDocsAnchors() {
        DocsPage model = docs.page("entities/model");
        //the text before the first heading first, code blocks are not headings, duplicates get a suffix
        assertThat(model.sections()).extracting(DocsSection::id).containsExactly(
            "entities/model",
            "entities/model#kinds",
            "entities/model#kind-huggingface",
            "entities/model#kind-huggingface_1",
            "entities/model#1-deploying-an-llm-vllmserve-text"
        );

        DocsSection kinds = docs.section("entities/model#kinds").section();
        assertThat(kinds.subsections()).containsExactly(
            "entities/model#kind-huggingface",
            "entities/model#kind-huggingface_1"
        );
        assertThat(kinds.markdown()).contains("## Kind `huggingface`", "#### Deep heading");
        assertThat(kinds.text()).doesNotContain("Kind `huggingface`");

        //headings of level 4 stay in the text of their section
        DocsSection second = docs.section("entities/model#kind-huggingface_1").section();
        assertThat(second.trail()).containsExactly("Kinds", "Kind `huggingface`");
        assertThat(second.text()).contains("Text under a level 4 heading.");
    }

    @Test
    void slugs() {
        assertThat(DocsParser.slug("1. Deploying an LLM (`vllmserve-text`)")).isEqualTo(
            "1-deploying-an-llm-vllmserve-text"
        );
        assertThat(DocsParser.slug("GPU or CPU")).isEqualTo("gpu-or-cpu");
        assertThat(DocsParser.slug("Café & [links](x.md) -- *too*")).isEqualTo("cafe-links-too");
    }

    @Test
    void linksBecomePageIds() {
        String model = docs.page("entities/model").markdown();
        assertThat(model).contains(
            "[Run Entity](entities/run)",
            "[the kinds](entities/model#kinds)",
            "[vLLM runtime](runtimes/vllmserve#gpu-or-cpu)",
            //unchanged: scheme, console route, code
            "[the hub](https://huggingface.co/)",
            "[the console](/-/demo/models)",
            "`[x](y.md)`"
        );
        //from the root of the bundle
        assertThat(docs.page("runtimes/kubeai").markdown()).contains("[vLLM Serve Runtime](runtimes/vllmserve)");

        assertThat(DocsParser.resolve("entities/model", "../../out.md")).isNull();
        assertThat(DocsParser.resolve("entities/model", "../llms.txt")).isNull();
    }

    @Test
    void commentsRemovedAndFootnotesPerSection() {
        String model = docs.page("entities/model").markdown();
        assertThat(model).doesNotContain("<!--", "GENERATED").contains("Upload the weights.");
        //the page keeps its footnotes
        assertThat(model).endsWith("[^model-schemas]: Model spec schemas");

        //a section carries the definitions it references, no other
        assertThat(docs.section("entities/model#kind-huggingface").section().markdown()).endsWith(
            "[^model-schemas]: Model spec schemas"
        );
        assertThat(docs.section("entities/model#1-deploying-an-llm-vllmserve-text").section().markdown()).isEqualTo(
            "# 1. Deploying an LLM (`vllmserve-text`)\n\nUpload the weights."
        );
    }

    @Test
    void search() {
        List<Docs.Located> hits = docs.search("serving language models on GPU", null, 5);
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).section().id()).isEqualTo("runtimes/vllmserve#gpu-or-cpu");

        assertThat(docs.search("serving language models on GPU", "entity", 5)).allSatisfy(h ->
            assertThat(h.page().type()).isEqualTo("entity")
        );
        //only stop words: nothing to search
        assertThat(docs.searchable("the of")).isFalse();
        assertThat(docs.search("the of", null, 5)).isEmpty();
    }
}
