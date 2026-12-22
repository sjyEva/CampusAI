package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.rag.RagTypes.Source;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** The provider proposes wording and selects terms. Only the server resolves sources and answer keys. */
@Component
class StudyDrafts {
    record Card(String title, String summary, String quote, Source source, String chapterTitle) {}
    record Outline(String status, List<Card> topics, boolean partial) {}
    record Notes(String status, String title, List<Card> notes, boolean partial) {}
    record Question(String prompt, List<String> options, int correct, String explanation, Source source, String quote) {}
    record Quiz(String status, List<Question> questions) {}

    private static final String CARDS = """
            仅用资料提取复习要点，按原序，每段最多一条。outline 为知识框架，突出概念与关系；
            notes 为复习笔记，优先回答 focus 提出的疑问，保留条件与易混点。跳过无实质内容的段落。
            输出 {"items":[{"id":1,"title":"原文中连续的关键词","summary":"简明的一句话","quote":"包含关键词的连续原文"}]}。
            id 使用给定序号。title 2 至 32 字，summary 120 字内，quote 6 至 240 字，逐字复制并保留原有换行。
            summary 的所有信息包括数值都必须有该段 quote 支持，不能猜测或引用外部知识。
            """;
    private static final String QUIZ = """
            选择最适合复习的原文句子，设计至多五道术语填空单选题。
            输出 {"items":[{"id":1,"quote":"一段连续原文","term":"原文中只出现一次的知识点","others":["干扰项甲","干扰项乙"]}]}。
            id 来自资料，quote 逐字复制并保留换行，12 至 180 字，保留必要条件。term 2 至 24 字。
            干扰项与知识点同类、不能与正确项同义，均不在该句出现。不要提供编号、答案位置或解释。
            """;
    private final StudyModel model;
    private final Bm25Engine engine;

    StudyDrafts(StudyModel model, Bm25Engine engine) {
        this.model = model;
        this.engine = engine;
    }

    Object cards(List<Source> sources, Map<String, String> chapters, String mode, String focus, boolean partial) {
        List<Card> rows = new ArrayList<>();
        boolean generated = false;
        var proposals = propose(sources, mode, focus);
        var seen = new HashSet<String>();
        for (int i = 0; i < sources.size(); i++) {
            Source source = sources.get(i);
            String chapter = chapters.getOrDefault(source.materialId(), "");
            JsonNode item = proposals.get(i);
            Card card = item == null ? null : validateCard(item, source, chapter);
            if (card != null) {
                generated = true;
            } else {
                String quote = excerpt(source.text());
                if (quote.isBlank()) continue;
                String title = source.heading() == null || source.heading().isBlank()
                        ? terms(quote).stream().limit(3).collect(java.util.stream.Collectors.joining(" · "))
                        : source.heading();
                card = new Card(title.isBlank() ? source.filename() : clip(title, 50), quote, quote, source, chapter);
            }
            if (seen.add(card.quote())) rows.add(card);
        }
        String status = status(rows, generated);
        partial |= rows.size() < sources.size() || sources.stream().anyMatch(s -> s.text().length() > 1200);
        if ("outline".equals(mode)) return new Outline(status, rows, partial);
        return new Notes(status, focus.isBlank() ? "课程复习笔记" : clip(focus, 80), rows, partial);
    }

    private Card validateCard(JsonNode item, Source source, String chapter) {
        String quote = text(item, "quote", 240);
        String title = text(item, "title", 32);
        String summary = text(item, "summary", 120);
        int at = source.text().indexOf(quote);
        if (quote.length() < 6 || at < 0 || title.length() < 2 || !quote.contains(title)
                || summary.isBlank() || !ClaimQuantities.supported(summary, source.text(), at, at + quote.length())
                || terms(summary).stream().noneMatch(quote::contains)) return null;
        return new Card(title, summary, quote, source, chapter);
    }

    Quiz quiz(List<Source> sources) {
        List<Question> questions = new ArrayList<>();
        Set<String> used = new HashSet<>();
        var suggestions = propose(sources, "quiz", "");
        for (var entry : suggestions.entrySet()) {
            JsonNode item = entry.getValue();
            Source source = sources.get(entry.getKey());
            String quote = text(item, "quote", 180);
            String term = text(item, "term", 24);
            var others = new LinkedHashSet<String>();
            if (!item.path("others").isArray() || item.path("others").size() > 3) continue;
            for (var word : item.path("others")) {
                if (word.isTextual() && word.textValue().length() <= 24) others.add(word.textValue().strip());
            }
            Question q = cloze(source, quote, term, others);
            if (q != null && used.add(term)) questions.add(q);
            if (questions.size() == 5) break;
        }
        if (!questions.isEmpty()) return new Quiz("generated", questions);

        // Without a model, use exact wording and other terms from the selected material.
        var pool = new LinkedHashSet<String>();
        for (Source source : sources) pool.addAll(terms(source.text()));
        for (Source source : sources) {
            for (String sentence : source.text().split("(?<=[。！？；])|\\R+")) {
                String quote = clip(sentence.strip(), 180);
                if (quote.length() < 12) continue;
                for (String term : terms(quote)) {
                    if (used.contains(term)) continue;
                    Question q = cloze(source, quote, term, pool);
                    if (q == null) continue;
                    used.add(term);
                    questions.add(q);
                    break;
                }
                if (questions.size() == 5) break;
            }
            if (questions.size() == 5) break;
        }
        return new Quiz(status(questions, false), questions);
    }

    private static Question cloze(Source source, String quote, String term, Set<String> others) {
        if (term.length() < 2 || quote.length() < 12 || !source.text().contains(quote)
                || quote.length() - term.length() < 8 || !quote.contains(term)
                || quote.indexOf(term) != quote.lastIndexOf(term) || quote.contains("____")) return null;
        var options = new ArrayList<String>();
        options.add(term);
        for (String word : others) {
            if (word.length() < 2 || word.length() > 24 || quote.contains(word) || word.contains(term)
                    || options.stream().anyMatch(word::equalsIgnoreCase)) continue;
            options.add(word);
            if (options.size() == 4) break;
        }
        if (options.size() < 2) {
            // A short, single-sentence handout may not contain any terms outside this sentence.
            for (String word : others) {
                if (word.length() >= 2 && word.length() <= 24 && !term.contains(word)
                        && !word.contains(term) && !word.equalsIgnoreCase(term)) {
                    options.add(word);
                    break;
                }
            }
        }
        if (options.size() < 2) return null;
        Collections.shuffle(options);
        return new Question("按原文填空：" + quote.replace(term, "____"), options, options.indexOf(term),
                "原文在空缺处使用了「" + term + "」。", source, quote);
    }

    private Map<Integer, JsonNode> propose(List<Source> sources, String mode, String focus) {
        if (sources.isEmpty() || !model.configured()) return Map.of();
        var inputs = IntStream.range(0, sources.size())
                .mapToObj(i -> Map.of("id", i + 1, "text", clip(sources.get(i).text(), 1200))).toList();
        var items = model.complete("quiz".equals(mode) ? QUIZ : CARDS,
                Map.of("mode", mode, "focus", focus, "sources", inputs), 2400, 30).path("items");
        if (!items.isArray() || items.size() > 10) return Map.of();
        var result = new java.util.LinkedHashMap<Integer, JsonNode>();
        for (var item : items) {
            JsonNode key = item.path("id");
            if (key.isIntegralNumber() && key.canConvertToInt() && key.intValue() > 0 && key.intValue() <= sources.size()) {
                result.putIfAbsent(key.intValue() - 1, item);
            }
        }
        return result;
    }

    private List<String> terms(String text) {
        return engine.tokenize(text).stream().distinct().filter(t -> t.length() >= 2 && t.length() <= 24)
                .filter(t -> t.codePoints().anyMatch(Character::isLetter) && text.contains(t))
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
    }

    private static String excerpt(String source) {
        return java.util.Arrays.stream(source.split("(?<=[。！？；])|\\R+")).map(String::strip)
                .filter(s -> s.length() >= 10).findFirst().map(s -> clip(s, 220)).orElseGet(() -> clip(source.strip(), 220));
    }

    private static String text(JsonNode item, String name, int max) {
        var value = item.path(name);
        if (!value.isTextual() || value.textValue().length() > max) return "";
        String s = value.textValue().strip();
        return s.contains("://") || s.contains("<") || s.contains("\u0000") ? "" : s;
    }

    private static String status(List<?> rows, boolean generated) {
        return rows.isEmpty() ? "no_evidence" : generated ? "generated" : "extractive";
    }

    private static String clip(String text, int length) {
        if (text.length() <= length) return text;
        return text.substring(0, Character.isHighSurrogate(text.charAt(length - 1)) ? length - 1 : length);
    }
}
