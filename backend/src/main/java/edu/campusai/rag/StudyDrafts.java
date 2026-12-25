package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.rag.RagTypes.Source;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
            从给定原句中选出有助于复习的要点。outline 按知识点梳理定义、条件和联系，尽量覆盖每份资料。
            notes 是复习笔记，有 focus 时只选择能回答该问题的原句。只采用资料中的事实，不推算，不猜测。
            每个 id 代表一个原句，每份资料可选择多个句子，最多十条。无需回抄原文，服务端会附上原句。
            输出 {"items":[{"id":1,"title":"原句中的一个术语","summary":"用一句话概括原句的知识点"}]}。
            title 是原句中连续的 2 至 32 字。summary 不超过 120 字，保留必要条件和数值单位。
            """;
    private static final String QUIZ = """
            从原句设计最多五道术语填空单选题，考查概念辨析、方法选用、适用条件和操作目的，覆盖不同知识点。
            优先挖去一个完整专业术语，让学生根据定义或用法选择。跳过课程安排、师生信息、考核、书目、目录和页脚。
            不挖通用动词、虚词、普通数字、姓名或专业术语的一部分。没有适合的原句时返回空数组。
            输出 {"items":[{"id":1,"term":"原句中只出现一次的知识点","others":["干扰项甲","干扰项乙"],"clue":"辨析所需的原句片段"}]}。
            clue 是同一原句中能区分选项的连续短语，5 至 40 字，不含待填术语。
            每个 id 代表一个原句，term 必须从该句中逐字选取，2 至 24 字。题干和答案由服务端按原句生成。
            干扰项与知识点同类、不能与正确项同义，均不在该句出现。不要提供编号、答案位置或解释。
            """;
    private record Line(Source source, String sentence, String concept) {
        Line(Source source, String sentence) { this(source, sentence, ""); }
    }

    private final StudyModel model;
    private final Bm25Engine engine;

    StudyDrafts(StudyModel model, Bm25Engine engine) {
        this.model = model;
        this.engine = engine;
    }

    Object cards(List<Source> sources, Map<String, String> chapters, String mode, String focus, boolean partial) {
        List<Card> rows = new ArrayList<>();
        boolean generated = false;
        var lines = lines(sources);
        var proposals = propose(lines, mode, focus);
        var seen = new HashSet<String>();
        for (int i = 0; i < sources.size(); i++) {
            Source source = sources.get(i);
            String chapter = chapters.getOrDefault(source.materialId(), "");
            boolean found = false;
            for (var entry : proposals.entrySet()) {
                var line = lines.get(entry.getKey());
                if (line.source() != source) continue;
                var card = validateCard(entry.getValue(), line, chapter);
                if (card != null && seen.add(card.quote())) {
                    generated = found = true;
                    rows.add(card);
                }
            }
            if (found || (!focus.isBlank() && !proposals.isEmpty())) continue;
            String quote = excerpt(source.text());
            if (quote.isBlank() || !seen.add(quote)) continue;
            String title = source.heading() == null || source.heading().isBlank()
                    ? topic(quote, source.filename()) : source.heading();
            rows.add(new Card(clip(title, 50), quote, quote, source, chapter));
        }
        if (rows.isEmpty() && !sources.isEmpty() && !focus.isBlank()) {
            Source first = sources.get(0);
            String quote = excerpt(first.text());
            if (!quote.isBlank()) rows.add(new Card(topic(quote, first.filename()), quote, quote, first, ""));
        }
        String status = status(rows, generated);
        partial |= rows.stream().map(c -> c.source().chunkId()).distinct().count() < sources.size() || sources.stream().anyMatch(s -> s.text().length() > 1200);
        if ("outline".equals(mode)) return new Outline(status, rows, partial);
        return new Notes(status, focus.isBlank() ? "课程复习笔记" : clip(focus, 80), rows, partial);
    }

    private Card validateCard(JsonNode item, Line line, String chapter) {
        Source source = line.source();
        String quote = line.sentence();
        if (item.has("quote") && !quote.equals(text(item, "quote", 240))) return null;
        String title = text(item, "title", 32);
        String summary = text(item, "summary", 120);
        int at = source.text().indexOf(quote);
        if (quote.length() < 6 || at < 0
                || summary.isBlank() || !ClaimQuantities.supported(summary, source.text(), at, at + quote.length())
                || terms(summary).stream().noneMatch(quote::contains)) return null;
        if (title.length() < 2 || !quote.contains(title)) title = topic(quote, source.filename());
        return new Card(title, summary, quote, source, chapter);
    }

    Quiz quiz(List<Source> sources) {
        List<Question> questions = new ArrayList<>();
        Set<String> used = new HashSet<>();
        // Use the same screened sentences for proposals, fallback prompts and distractors.
        var lines = quizLines(sources);
        var suggestions = propose(lines, "quiz", "");
        Set<String> usedQuotes = new HashSet<>();
        for (var entry : suggestions.entrySet()) {
            JsonNode item = entry.getValue();
            Line line = lines.get(entry.getKey());
            String quote = line.sentence();
            if (item.has("quote") && !quote.equals(text(item, "quote", 180))) continue;
            String term = text(item, "term", 24);
            if (!term.equals(line.concept()) && line.concept().contains(term)) continue;
            var others = new LinkedHashSet<String>();
            if (!item.path("others").isArray() || item.path("others").size() > 3) continue;
            for (var word : item.path("others")) {
                if (word.isTextual() && QuizContent.validTerm(word.textValue().strip())) others.add(word.textValue().strip());
            }
            Question q = cloze(line, term, others, lines, text(item, "clue", 40));
            if (q != null && !used.contains(term) && usedQuotes.add(quote)) {
                used.add(term);
                questions.add(q);
            }
            if (questions.size() == 5) break;
        }
        if (questions.size() == 5) return new Quiz("generated", questions);
        boolean generated = !questions.isEmpty();

        for (var line : lines) {
            String quote = line.sentence();
            String term = line.concept();
            if (used.contains(term) || usedQuotes.contains(quote)) continue;
            Question q = cloze(line, term, new LinkedHashSet<>(), lines, "");
            if (q == null) continue;
            usedQuotes.add(quote);
            used.add(term);
            questions.add(q);
            if (questions.size() == 5) break;
        }
        return new Quiz(status(questions, generated), questions);
    }

    private static List<Line> quizLines(List<Source> sources) {
        var files = new LinkedHashMap<String, List<Line>>();
        var seen = new HashSet<String>();
        for (Source source : sources) {
            for (String raw : source.text().split("(?<=[。！？；])|\\R+")) {
                String sentence = raw.strip();
                String concept = QuizContent.subject(sentence);
                if (concept.isEmpty() || !seen.add(sentence)) continue;
                files.computeIfAbsent(source.materialId(), ignored -> new ArrayList<>()).add(new Line(source, sentence, concept));
            }
        }
        // Bound the provider input and give each contributing file a turn, even offline.
        var queues = new ArrayList<ArrayDeque<Line>>();
        for (var file : files.values()) {
            file.sort(Comparator.comparingInt(l -> QuizContent.rank(l.concept(), l.sentence())));
            queues.add(new ArrayDeque<>(file));
        }
        var lines = new ArrayList<Line>();
        while (!queues.isEmpty() && lines.size() < 60) {
            for (var queue : queues) {
                lines.add(queue.remove());
                if (lines.size() == 60) break;
            }
            queues.removeIf(ArrayDeque::isEmpty);
        }
        return lines;
    }

    private static Question cloze(Line line, String term, Set<String> others, List<Line> candidates, String clue) {
        Source source = line.source();
        String quote = line.sentence();
        if (!QuizContent.validTerm(term) || !source.text().contains(quote)
                || quote.length() - term.length() < 8 || !quote.contains(term)
                || quote.indexOf(term) != quote.lastIndexOf(term) || quote.contains("____")) return null;
        // Prefer other concepts from the same handout before drawing from the rest of the course.
        for (Line candidate : candidates) {
            if (candidate.source().materialId().equals(source.materialId())) others.add(candidate.concept());
        }
        for (Line candidate : candidates) others.add(candidate.concept());
        String stem = quote.replace(term, "____");
        var options = new ArrayList<String>();
        options.add(term);
        for (String word : others) {
            if (stem.contains(word)
                    || options.stream().anyMatch(word::equalsIgnoreCase)) continue;
            options.add(word);
            if (options.size() == 4) break;
        }
        if (options.size() < 2) return null;
        Collections.shuffle(options);
        String subject = line.concept();
        if (clue.length() < 5 || !quote.contains(clue) || clue.contains(term)) {
            clue = quote.substring(quote.indexOf(subject) + subject.length()).strip()
                    .replaceFirst("^(?:是指|是|指的是|定义为|用于|通过|通常|主要|应当|应)", "")
                    .split("，例如|，比如|[。；]", 2)[0].strip();
        }
        String explanation = !clue.contains(term) && clue.length() >= 5 ? "识别「" + term + "」的关键是「" + clue + "」。"
                : "本题考查「" + subject + "」，原文中的关键表述是「" + term + "」。";
        return new Question("按原文填空：" + stem, options, options.indexOf(term),
                explanation, source, quote);
    }

    private static List<Line> lines(List<Source> sources) {
        var units = new ArrayList<Line>();
        for (Source source : sources) {
            var sentences = java.util.Arrays.stream(clip(source.text(), 1200).split("(?<=[。！？；])|\\R+"))
                    .map(String::strip).filter(t -> t.length() >= 6 && t.length() <= 240)
                    .limit(12).toList();
            for (String sentence : sentences) units.add(new Line(source, sentence));
        }
        return units;
    }

    private String topic(String quote, String filename) {
        String lead = quote.split("通常|通过|是指|应当|应写|描述|用于|包括|表示|需要|定义|是在|采用|[，：。]", 2)[0].strip();
        if (lead.length() >= 2 && lead.length() <= 18) return lead;
        return terms(quote).stream().findFirst().orElse(filename);
    }

    private Map<Integer, JsonNode> propose(List<Line> sources, String mode, String focus) {
        if (sources.isEmpty() || !model.configured()) return Map.of();
        var files = sources.stream().map(l -> l.source().materialId()).distinct().toList();
        var inputs = IntStream.range(0, sources.size())
                .mapToObj(i -> Map.of("id", i + 1, "text", sources.get(i).sentence(), "file", files.indexOf(sources.get(i).source().materialId()) + 1)).toList();
        var items = model.complete("quiz".equals(mode) ? QUIZ : CARDS,
                Map.of("mode", mode, "focus", focus, "sources", inputs), 2400, 30).path("items");
        // A model may annotate every sentence despite the requested item count. Validate IDs
        // and cap the result locally, alternating documents so the last chapter still appears.
        if (!items.isArray() || items.size() > 120) return Map.of();
        var byFile = new java.util.LinkedHashMap<String, java.util.ArrayDeque<Integer>>();
        var valid = new java.util.HashMap<Integer, JsonNode>();
        for (var item : items) {
            JsonNode key = item.path("id");
            if (key.isIntegralNumber() && key.canConvertToInt() && key.intValue() > 0 && key.intValue() <= sources.size()) {
                int index = key.intValue() - 1;
                if (valid.putIfAbsent(index, item) == null) {
                    String file = sources.get(index).source().materialId();
                    byFile.computeIfAbsent(file, ignored -> new java.util.ArrayDeque<>()).add(index);
                }
            }
        }
        var result = new java.util.LinkedHashMap<Integer, JsonNode>();
        while (result.size() < Math.min(10, valid.size())) {
            for (var queue : byFile.values()) {
                if (!queue.isEmpty()) {
                    int index = queue.remove();
                    result.put(index, valid.get(index));
                    if (result.size() == 10) break;
                }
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
