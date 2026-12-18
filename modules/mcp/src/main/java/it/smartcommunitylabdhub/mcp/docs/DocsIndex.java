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
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.springframework.lang.Nullable;

/**
 * In-memory full text index of the sections of the docs: BM25, English analyzer, one document per section. Queries
 * are plain text, never parsed as a query syntax: their terms are ORed over the fields, with boosts.
 */
final class DocsIndex {

    private static final String ID = "id";
    private static final String TYPE = "type";
    //searched fields and boosts: heading trail and page title first, then description and tags, then the text
    private static final Map<String, Float> FIELDS = Map.of(
        "trail",
        3f,
        "title",
        3f,
        "description",
        2f,
        "tags",
        2f,
        "body",
        1f
    );
    //terms of a query: within the clause limit of lucene (terms x fields)
    static final int MAX_TERMS = 32;

    private final Analyzer analyzer = new EnglishAnalyzer();
    private final IndexSearcher searcher;

    DocsIndex(Collection<DocsPage> pages) {
        ByteBuffersDirectory directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            for (DocsPage page : pages) {
                for (DocsSection section : page.sections()) {
                    writer.addDocument(document(page, section));
                }
            }
            writer.commit();
            searcher = new IndexSearcher(DirectoryReader.open(directory));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Document document(DocsPage page, DocsSection section) {
        Document doc = new Document();
        doc.add(new StoredField(ID, section.id()));
        doc.add(new StringField(TYPE, page.type(), Field.Store.NO));
        doc.add(new TextField("trail", String.join(" ", section.trail()), Field.Store.NO));
        doc.add(new TextField("title", page.title(), Field.Store.NO));
        if (page.description() != null) {
            doc.add(new TextField("description", page.description(), Field.Store.NO));
        }
        doc.add(new TextField("tags", String.join(" ", page.tags()), Field.Store.NO));
        doc.add(new TextField("body", DocsParser.plain(section.text()), Field.Store.NO));
        return doc;
    }

    /**
     * The analyzed terms of a query, empty when it has none (ex. only stop words)
     */
    List<String> terms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        try (TokenStream stream = analyzer.tokenStream("body", query)) {
            CharTermAttribute term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken() && terms.size() < MAX_TERMS) {
                terms.add(term.toString());
            }
            stream.end();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ArrayList<>(terms);
    }

    record Hit(String id, float score) {}

    /**
     * The best sections for the terms, best first
     */
    List<Hit> search(List<String> terms, @Nullable String type, int limit) {
        BooleanQuery.Builder any = new BooleanQuery.Builder();
        for (String term : terms) {
            FIELDS.forEach((field, boost) ->
                any.add(new BoostQuery(new TermQuery(new Term(field, term)), boost), BooleanClause.Occur.SHOULD)
            );
        }
        BooleanQuery.Builder query = new BooleanQuery.Builder().add(any.build(), BooleanClause.Occur.MUST);
        if (type != null) {
            query.add(new TermQuery(new Term(TYPE, type)), BooleanClause.Occur.FILTER);
        }

        try {
            List<Hit> hits = new ArrayList<>();
            for (ScoreDoc hit : searcher.search(query.build(), limit).scoreDocs) {
                hits.add(new Hit(searcher.storedFields().document(hit.doc).get(ID), hit.score));
            }
            return hits;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
