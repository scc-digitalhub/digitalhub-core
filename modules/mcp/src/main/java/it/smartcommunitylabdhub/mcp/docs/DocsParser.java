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

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.lang.Nullable;

/**
 * Ingestion of one Markdown file of an OKF bundle (the {@code knowledge/} folder of the docs repository).
 * <ul>
 * <li>front matter: {@code type} is required, a file without it is not a page; {@code title}, {@code description},
 * {@code tags}, {@code status} are kept, other keys ignored;</li>
 * <li>HTML comments are removed, code blocks kept as they are;</li>
 * <li>links to {@code .md} files become page ids: relative links against the folder of the page, links starting with
 * {@code /} from the root of the bundle, {@code #anchor} links against the page itself; links with a scheme, to other
 * files or out of the bundle are unchanged;</li>
 * <li>headings get the anchors of MkDocs {@code toc} (default slugify, {@code _1} suffixes for duplicates); headings
 * of level 1 to 3 start sections;</li>
 * <li>footnote definitions stay in the page, out of the sections: a section carries the ones it references.</li>
 * </ul>
 */
public final class DocsParser {

    /**
     * OKF reserved files, not concepts
     */
    public static final Set<String> RESERVED = Set.of("index.md", "log.md");

    static final int SECTION_LEVEL = 3;

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})");
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?(?:[ \\t]+#+)?[ \\t]*$");
    private static final Pattern FOOTNOTE_DEF = Pattern.compile("^\\[\\^([^\\]]+)\\]:.*$");
    private static final Pattern FOOTNOTE_REF = Pattern.compile("\\[\\^([^\\]]+)\\](?!:)");
    private static final Pattern LINK = Pattern.compile(
        "(!?)\\[((?:[^\\]\\\\]|\\\\.)*)\\]\\(([^)\\s]+)((?:\\s+\"[^\"]*\")?)\\)"
    );
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:");
    private static final Pattern SLUG_DROP = Pattern.compile("[^\\w\\s-]");
    private static final Pattern SLUG_SEPARATORS = Pattern.compile("[-\\s]+");
    private static final Pattern UNIQUE = Pattern.compile("^(.*)_([0-9]+)$");

    private DocsParser() {}

    /**
     * The page of a file, null when the file has no {@code type} (not a concept)
     *
     * @param path path of the file within the bundle, ex. {@code runtimes/vllmserve.md}
     * @throws IllegalArgumentException on front matter that is not YAML
     */
    @Nullable
    public static DocsPage parse(String path, String content) {
        String text = content.replace("\r\n", "\n");
        Map<String, Object> front = Map.of();
        String body = text;
        if (text.startsWith("---\n")) {
            int end = text.indexOf("\n---", 3);
            while (end >= 0 && !(end + 4 == text.length() || text.charAt(end + 4) == '\n')) {
                end = text.indexOf("\n---", end + 4);
            }
            if (end >= 0) {
                front = frontMatter(path, text.substring(4, end + 1));
                body = end + 4 >= text.length() ? "" : text.substring(end + 5);
            }
        }

        String type = string(front.get("type"));
        if (type == null) {
            return null;
        }

        String id = pageId(path);
        String title = string(front.get("title"));
        return build(
            id,
            type,
            title != null ? title : id,
            string(front.get("description")),
            tags(front.get("tags")),
            string(front.get("status")),
            body
        );
    }

    /**
     * The OKF concept id of a file: its path without {@code .md}
     */
    public static String pageId(String path) {
        return path.endsWith(".md") ? path.substring(0, path.length() - 3) : path;
    }

    public static boolean reserved(String path) {
        int slash = path.lastIndexOf('/');
        return RESERVED.contains(slash >= 0 ? path.substring(slash + 1) : path);
    }

    private static Map<String, Object> frontMatter(String path, String yaml) {
        if (yaml.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = YAML.readValue(yaml, MAP);
            return map != null ? map : Map.of();
        } catch (IOException e) {
            throw new IllegalArgumentException("invalid front matter in " + path + ": " + e.getMessage(), e);
        }
    }

    @Nullable
    private static String string(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).strip();
        return s.isEmpty() ? null : s;
    }

    private static List<String> tags(@Nullable Object value) {
        if (value instanceof Collection<?> c) {
            return c.stream().map(DocsParser::string).filter(s -> s != null).toList();
        }
        String s = string(value);
        return s != null ? List.of(s) : List.of();
    }

    /*
     * Body: lines without comments and with links rewritten, headings found outside code blocks
     */
    private static DocsPage build(
        String id,
        String type,
        String title,
        @Nullable String description,
        List<String> tags,
        @Nullable String status,
        String body
    ) {
        List<String> lines = new ArrayList<>();
        //per line: heading level (0 none), heading text, footnote definition
        List<Integer> levels = new ArrayList<>();
        List<String> headings = new ArrayList<>();
        List<Boolean> footnotes = new ArrayList<>();
        Map<String, String> definitions = new LinkedHashMap<>();

        String fence = null;
        boolean comment = false;
        String footnote = null;
        for (String raw : body.split("\n", -1)) {
            if (fence != null) {
                //inside a code block: verbatim
                Matcher f = FENCE.matcher(raw);
                if (f.find() && f.group(1).charAt(0) == fence.charAt(0) && f.group(1).length() >= fence.length()) {
                    fence = null;
                }
                add(lines, levels, headings, footnotes, raw, 0, null, false);
                continue;
            }

            //comments, possibly over several lines
            StringBuilder kept = new StringBuilder();
            String rest = raw;
            boolean removed = comment;
            while (true) {
                if (comment) {
                    int close = rest.indexOf("-->");
                    if (close < 0) {
                        rest = "";
                        break;
                    }
                    rest = rest.substring(close + 3);
                    comment = false;
                }
                int open = rest.indexOf("<!--");
                if (open < 0) {
                    kept.append(rest);
                    break;
                }
                kept.append(rest, 0, open);
                rest = rest.substring(open + 4);
                comment = true;
                removed = true;
            }
            String line = kept.toString();
            if (removed && line.isBlank()) {
                continue;
            }

            Matcher f = FENCE.matcher(line);
            if (f.find()) {
                footnote = null;
                fence = f.group(1);
                add(lines, levels, headings, footnotes, line, 0, null, false);
                continue;
            }

            line = rewriteLinks(id, line);
            Matcher h = HEADING.matcher(line);
            if (h.matches()) {
                footnote = null;
                String text = h.group(2) != null ? h.group(2).strip() : "";
                add(lines, levels, headings, footnotes, line, h.group(1).length(), text, false);
                continue;
            }

            Matcher d = FOOTNOTE_DEF.matcher(line);
            if (d.matches()) {
                footnote = d.group(1);
                definitions.put(footnote, line);
                add(lines, levels, headings, footnotes, line, 0, null, true);
                continue;
            }
            //continuation of a footnote definition: indented, right after it
            if (footnote != null && line.startsWith("    ")) {
                definitions.put(footnote, definitions.get(footnote) + "\n" + line);
                add(lines, levels, headings, footnotes, line, 0, null, true);
                continue;
            }
            footnote = null;
            add(lines, levels, headings, footnotes, line, 0, null, false);
        }

        return new DocsPage(
            id,
            type,
            title,
            description,
            tags,
            status,
            join(lines, 0, lines.size(), null),
            sections(id, lines, levels, headings, footnotes, definitions)
        );
    }

    private static void add(
        List<String> lines,
        List<Integer> levels,
        List<String> headings,
        List<Boolean> footnotes,
        String line,
        int level,
        @Nullable String heading,
        boolean footnote
    ) {
        lines.add(line);
        levels.add(level);
        headings.add(heading);
        footnotes.add(footnote);
    }

    private static List<DocsSection> sections(
        String id,
        List<String> lines,
        List<Integer> levels,
        List<String> headings,
        List<Boolean> footnotes,
        Map<String, String> definitions
    ) {
        int n = lines.size();
        //anchors of every heading, in document order, as MkDocs assigns them
        String[] anchors = new String[n];
        Set<String> used = new HashSet<>();
        for (int i = 0; i < n; i++) {
            if (levels.get(i) > 0) {
                anchors[i] = unique(slug(headings.get(i)), used);
            }
        }

        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (levels.get(i) > 0 && levels.get(i) <= SECTION_LEVEL) {
                starts.add(i);
            }
        }

        List<DocsSection> sections = new ArrayList<>();
        int first = starts.isEmpty() ? n : starts.get(0);
        String intro = join(lines, 0, first, footnotes);
        if (!intro.isBlank()) {
            sections.add(new DocsSection(id, null, 0, List.of(), withFootnotes(intro, definitions), intro, List.of()));
        }

        Deque<Integer> stack = new ArrayDeque<>();
        for (int s = 0; s < starts.size(); s++) {
            int line = starts.get(s);
            int level = levels.get(line);
            int own = s + 1 < starts.size() ? starts.get(s + 1) : n;
            int end = n;
            List<String> subsections = new ArrayList<>();
            for (int t = s + 1; t < starts.size(); t++) {
                if (levels.get(starts.get(t)) <= level) {
                    end = starts.get(t);
                    break;
                }
                subsections.add(id + "#" + anchors[starts.get(t)]);
            }

            while (!stack.isEmpty() && levels.get(stack.peek()) >= level) {
                stack.pop();
            }
            stack.push(line);
            List<String> trail = new ArrayList<>();
            stack.descendingIterator().forEachRemaining(i -> trail.add(headings.get(i)));

            sections.add(
                new DocsSection(
                    id + "#" + anchors[line],
                    anchors[line],
                    level,
                    List.copyOf(trail),
                    withFootnotes(join(lines, line, end, footnotes), definitions),
                    //own text: up to the next section, headings of level 4 to 6 included
                    join(lines, line + 1, own, footnotes),
                    List.copyOf(subsections)
                )
            );
        }
        return List.copyOf(sections);
    }

    private static String join(List<String> lines, int from, int to, @Nullable List<Boolean> skip) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (skip == null || !skip.get(i)) {
                sb.append(lines.get(i)).append('\n');
            }
        }
        return sb.toString().strip();
    }

    private static String withFootnotes(String markdown, Map<String, String> definitions) {
        Set<String> refs = new LinkedHashSet<>();
        Matcher m = FOOTNOTE_REF.matcher(markdown);
        while (m.find()) {
            refs.add(m.group(1));
        }
        StringBuilder sb = new StringBuilder(markdown);
        boolean first = true;
        for (String ref : refs) {
            String definition = definitions.get(ref);
            if (definition != null) {
                sb.append(first ? "\n\n" : "\n").append(definition);
                first = false;
            }
        }
        return sb.toString();
    }

    /*
     * Links
     */

    static String rewriteLinks(String pageId, String line) {
        if (line.indexOf("](") < 0) {
            return line;
        }
        List<int[]> code = codeSpans(line);
        Matcher m = LINK.matcher(line);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            int start = m.start();
            boolean inCode = code.stream().anyMatch(r -> start >= r[0] && start < r[1]);
            String target = inCode ? null : resolve(pageId, m.group(3));
            String replacement = target == null
                ? m.group()
                : m.group(1) + "[" + m.group(2) + "](" + target + m.group(4) + ")";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * The page id (with anchor) a link points to, null to keep the link as it is
     */
    @Nullable
    static String resolve(String pageId, String target) {
        if (SCHEME.matcher(target).find()) {
            return null;
        }
        int hash = target.indexOf('#');
        String path = hash >= 0 ? target.substring(0, hash) : target;
        String anchor = hash >= 0 ? target.substring(hash) : "";
        if (path.isEmpty()) {
            return anchor.length() > 1 ? pageId + anchor : null;
        }
        if (!path.endsWith(".md")) {
            return null;
        }

        Deque<String> parts = new ArrayDeque<>();
        if (!path.startsWith("/")) {
            int slash = pageId.lastIndexOf('/');
            if (slash > 0) {
                for (String p : pageId.substring(0, slash).split("/")) {
                    parts.addLast(p);
                }
            }
        }
        for (String p : path.split("/")) {
            if (p.isEmpty() || p.equals(".")) {
                continue;
            }
            if (p.equals("..")) {
                if (parts.isEmpty()) {
                    //out of the bundle
                    return null;
                }
                parts.removeLast();
            } else {
                parts.addLast(p);
            }
        }
        return parts.isEmpty() ? null : pageId(String.join("/", parts)) + anchor;
    }

    /*
     * [start, end) of the inline code spans of a line
     */
    private static List<int[]> codeSpans(String line) {
        List<int[]> spans = new ArrayList<>();
        int i = 0;
        while (i < line.length()) {
            if (line.charAt(i) != '`') {
                i++;
                continue;
            }
            int run = i;
            while (run < line.length() && line.charAt(run) == '`') {
                run++;
            }
            String ticks = line.substring(i, run);
            int close = line.indexOf(ticks, run);
            while (close >= 0 && close + ticks.length() < line.length() && line.charAt(close + ticks.length()) == '`') {
                close = line.indexOf(ticks, close + ticks.length() + 1);
            }
            if (close < 0) {
                i = run;
                continue;
            }
            spans.add(new int[] { i, close + ticks.length() });
            i = close + ticks.length();
        }
        return spans;
    }

    /*
     * Anchors: the default slugify of Python-Markdown's toc extension, on the text of the heading as rendered
     */

    static String slug(String heading) {
        String text = LINK.matcher(heading).replaceAll(m -> Matcher.quoteReplacement(m.group(2)));
        StringBuilder rendered = new StringBuilder();
        List<int[]> code = codeSpans(text);
        int i = 0;
        for (int[] span : code) {
            rendered.append(text.substring(i, span[0]).replace("*", ""));
            String inner = text.substring(span[0], span[1]).replaceAll("^`+|`+$", "");
            rendered.append(inner.strip());
            i = span[1];
        }
        rendered.append(text.substring(i).replace("*", ""));

        String value = Normalizer.normalize(rendered.toString(), Normalizer.Form.NFKD).replaceAll("[^\\p{ASCII}]", "");
        value = SLUG_DROP.matcher(value).replaceAll("").strip().toLowerCase(Locale.ROOT);
        return SLUG_SEPARATORS.matcher(value).replaceAll("-");
    }

    static String unique(String id, Set<String> used) {
        String value = id;
        while (value.isEmpty() || used.contains(value)) {
            Matcher m = UNIQUE.matcher(value);
            value = m.matches() ? m.group(1) + "_" + (Integer.parseInt(m.group(2)) + 1) : value + "_1";
        }
        used.add(value);
        return value;
    }

    /**
     * Text for search and snippets: link targets and footnote references left out
     */
    public static String plain(String markdown) {
        String text = FOOTNOTE_REF.matcher(markdown).replaceAll("");
        return LINK.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(2)));
    }
}
