package edu.campusai.rag;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Small-corpus BM25 baseline. The caller supplies only one authorized course's
 * published, current-version chunks. A fresh index avoids stale publication or
 * version caches; the authoritative metadata must still be checked by the caller.
 */
@Component
public class Bm25Engine {
    public static final double K1 = 1.2;
    public static final double B = 0.75;
    public static final int MAX_QUERY_TERMS = 64;
    public static final int MAX_QUERY_CHARS = 500;

    // These words carry little topical meaning in course questions. Both query
    // and document lengths use the same analyzer and stop-word policy.
    private static final Set<String> QUESTION_STOP_WORDS = Set.of(
            "什么", "如何", "为什么", "怎样", "哪些", "是否", "怎么", "多少", "什么样",
            "请", "问", "一下", "介绍", "解释", "说明", "有关", "关于", "分别",
            "一个", "一种", "进行", "可以", "能够", "是", "的", "了", "吗", "呢",
            "what", "how", "why", "which", "who", "where", "when", "please", "pleas",
            "explain", "describe", "describ", "does", "do", "did", "could", "would");

    // SmartChineseAnalyzer can split BM25, MC/DC or C++ into ordinary terms.
    // Preserve explicitly named identifiers as an additional precision boundary;
    // this does not imply that a candidate answers the question semantically.
    private static final Pattern ASCII_IDENTIFIER = Pattern.compile(
            "(?<![A-Za-z0-9_+#])[A-Za-z][A-Za-z0-9]*(?:[./_\\-][A-Za-z0-9]+|[+#]+[A-Za-z0-9]*)*(?![A-Za-z0-9_+#])");
    private static final Pattern NAMED_VERSION = Pattern.compile(
            "(?<![A-Za-z0-9_])([A-Za-z][A-Za-z0-9+#._-]*)[ \\t]+([vV]?\\d+(?:\\.\\d+)*)(?![A-Za-z0-9_])");
    private static final Pattern HOW_TO = Pattern.compile("如何|怎样|怎么|(?:方法|公式|步骤)(?:是什么|有哪些|是怎样的)");
    private static final Pattern SPACE = Pattern.compile("(?U)\\s+");
    private static final Pattern KEYWORD_BREAK = Pattern.compile("(?U)[\\s,、]+");
    private static final Pattern FINAL_PUNCTUATION = Pattern.compile("[!?。.]+$");
    private static final Pattern HAN_WORD = Pattern.compile("\\p{IsHan}{2,}");
    private static final Set<String> WEAK_SUFFIXES = Set.of("化", "性");
    private static final Pattern ENGLISH_SUFFIX = Pattern.compile(
            "-(?:based|related|specific|enabled|driven|only|compatible)$");
    // A contrast or English sentence boundary can end an omission without a comma.
    private static final Pattern SCOPE_BREAK = Pattern.compile("(?<!不)但|而是|却|然而|\\.(?=\\s)");
    // Capture the omission itself. An introductory topic is part of the scope
    // statement, not an independent explanation of the requested procedure.
    private static final Pattern SCOPE_EXCLUSION = Pattern.compile(
            "(?:本(?:章|节|段|文|页|课程)|(?:本|该|这份)?(?:资料|讲义|课件)|此处)"
                    + "(?:(?:仅|只|主要)?(?:讲解|介绍|说明|给出|讨论|关注|描述|涵盖)[^，,。；;！？!?\\n]*[，,])?\\h*"
                    + "((?:不|未|没有)(?:给出|介绍|涉及|展开|提供|解释|讨论|涵盖|讲解|描述|列出|包含)"
                    + "[^，,。；;！？!?\\n]*"
                    + "(?:[，,]\\h*(?:不能|不可|无法)[^，,。；;！？!?\\n]*(?:推断|推导|得出|确定|判断)[^，,。；;！？!?\\n]*)?)");
    private static final Set<String> ORDINARY_ENGLISH_WORDS = Set.of(
            "a", "i", "an", "the", "and", "or", "not", "is", "are", "was", "were", "be", "been", "being",
            "of", "to", "in", "on", "at", "for", "from", "with", "by", "as", "it", "its", "this", "that",
            "these", "those", "can", "will", "shall", "should", "may", "must", "has", "have", "had",
            "chapter", "section", "page", "figure", "table", "question", "top", "example", "version");

    private final double minimumCoverage;

    public Bm25Engine(@Value("${campusai.rag.minimum-coverage:0.5}") double minimumCoverage) {
        if (!Double.isFinite(minimumCoverage) || minimumCoverage <= 0 || minimumCoverage > 1) {
            throw new IllegalArgumentException("检索词覆盖率必须大于 0 且不超过 1");
        }
        this.minimumCoverage = minimumCoverage;
    }

    /**
     * Uses distinct query terms and the Robertson/Lucene non-negative IDF:
     * log(1 + (N - df + 0.5) / (df + 0.5)). Length is the analyzed token count.
     * Coverage is matched distinct query terms / all distinct query terms. It is
     * a conservative lexical gate, not a probability or proof of answer support.
     */
    public List<Hit> search(List<Document> documents, String query, int limit) {
        if (documents == null) {
            throw new IllegalArgumentException("检索资料不能为空");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("检索结果数量必须在 1 到 100 之间");
        }
        if (query == null || query.isBlank()) {
            return List.of();
        }
        if (query.length() > MAX_QUERY_CHARS) {
            throw new IllegalArgumentException("问题不能超过 " + MAX_QUERY_CHARS + " 个字符");
        }
        // Reuse analysis components only within this request. Closing each token
        // stream before the next input keeps document boundaries independent.
        try (SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer()) {
            return search(documents, query, limit, analyzer);
        }
    }

    private List<Hit> search(List<Document> documents, String query, int limit, SmartChineseAnalyzer analyzer) {
        Composition composition = Composition.parse(query);
        if (composition != null) query = composition.subject();
        Set<String> queryTerms = new LinkedHashSet<>(tokenize(query, analyzer));
        Set<String> identifiers = requiredIdentifiers(query);
        if (queryTerms.size() > MAX_QUERY_TERMS) {
            throw new IllegalArgumentException("问题包含过多检索词，请缩小问题范围");
        }
        if (queryTerms.isEmpty() || documents.isEmpty()) {
            return List.of();
        }
        var evidenceRequirement = CandidateEvidenceConstraints.forQuery(query,
                text -> tokenize(text, analyzer, identifiers));
        boolean howTo = HOW_TO.matcher(query).find() && !CandidateEvidenceConstraints.asksAboutCoverage(query);
        var topic = topicFor(query, queryTerms, analyzer);

        List<IndexedDocument> index = new ArrayList<>(documents.size());
        Map<String, Integer> documentFrequencies = new HashMap<>();
        Set<String> ids = new HashSet<>();
        long totalLength = 0;
        for (Document document : documents) {
            if (document == null || document.id() == null || document.id().isBlank()
                    || document.text() == null || !ids.add(document.id())) {
                throw new IllegalArgumentException("检索片段必须包含唯一编号和原文");
            }
            List<String> tokens = tokenize(document.text(), analyzer, identifiers);
            if (tokens.isEmpty()) {
                continue;
            }
            Map<String, Integer> frequencies = new HashMap<>();
            for (String term : tokens) {
                // Retain only query frequencies. BM25 length still counts every token.
                if (queryTerms.contains(term)) frequencies.merge(term, 1, Integer::sum);
            }
            for (String term : frequencies.keySet()) {
                documentFrequencies.merge(term, 1, Integer::sum);
            }
            boolean eligible = (double) frequencies.size() / queryTerms.size() >= minimumCoverage
                    && topic.accepts(document.text(), frequencies.keySet())
                    && (identifiers.isEmpty() || identifierInventory(document.text()).containsAll(identifiers))
                    && evidenceRequirement.evaluate(document.text()).accepted()
                    && (!howTo || supportsMethod(document.text(), queryTerms, identifiers, analyzer, topic));
            index.add(new IndexedDocument(document.id(), frequencies, tokens.size(),
                    eligible));
            totalLength += tokens.size();
        }
        if (index.isEmpty()) {
            return List.of();
        }
        double averageLength = (double) totalLength / index.size();
        List<Hit> hits = new ArrayList<>();
        for (IndexedDocument document : index) {
            // Apply the explicit evidence constraints before Top K, so an
            // unsupported high-scoring definition cannot displace a usable value.
            if (!document.eligible()) continue;
            double score = 0;
            for (String term : queryTerms) {
                int frequency = document.frequencies().getOrDefault(term, 0);
                if (frequency == 0) {
                    continue;
                }
                int df = documentFrequencies.get(term);
                double idf = Math.log(1.0 + (index.size() - df + 0.5) / (df + 0.5));
                double normalization = K1 * (1 - B + B * document.length() / averageLength);
                score += idf * frequency * (K1 + 1) / (frequency + normalization);
            }
            double coverage = (double) document.frequencies().size() / queryTerms.size();
            if (score > 0) {
                hits.add(new Hit(document.id(), score, coverage));
            }
        }
        if (composition != null) hits = composition.select(hits, documents);
        return hits.stream()
                .sorted(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::id))
                .limit(limit)
                .toList();
    }

    // A requested number of parts describes the answer, not a keyword to find in the document.
    record Composition(String subject, int count, Pattern head) {
        private static final Pattern QUERY = Pattern.compile(
                "^(?:请问[,，]?)?([\\p{IsHan}A-Za-z0-9]{2,24}?)(?:是)?由哪([二两三四五六七八九2-9])个?部分组成的?[呢吗?。]*$");
        private static final Pattern ITEMS = Pattern.compile("[、+]|以及|及|和|与");
        private static final Pattern LABEL = Pattern.compile("(?![0-9]+$)[\\p{IsHan}A-Za-z0-9]{1,24}");
        private static final Pattern BILINGUAL = Pattern.compile("([\\p{IsHan}]{1,12})\\h*\\(\\h*[A-Za-z ]{2,32}\\)\\h*:");
        private static final Pattern END = Pattern.compile("(?:(?:([二两三四五六七八九2-9])个?)?部分)?组成$|的(?:完整)?集合$");

        private static int number(String token) {
            int n = "〇一二三四五六七八九".indexOf(token.replace("两", "二"));
            return n > 0 ? n : Integer.parseInt(token);
        }

        static Composition parse(String question) {
            if (!question.contains("组成")) return null;
            String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC).replaceAll("\\h+", "");
            Matcher match = QUERY.matcher(normalized);
            if (!match.matches()) return null;
            String subject = match.group(1);
            Pattern head = Pattern.compile("(?<![\\p{IsHan}A-Za-z0-9])" + Pattern.quote(subject)
                    + "(?:\\h*\\([A-Za-z ]{1,40}\\))?\\h*(是由|由|是|包括|包含|分为|的组成|=|:|(?=\\R))\\h*");
            return new Composition(subject, number(match.group(2)), head);
        }

        // Filter before top K. Prefer an explicit X=A+B+... over a passing mention
        // of the same list. BM25 still orders the eligible passages within each tier.
        List<Hit> select(List<Hit> hits, List<Document> documents) {
            if (hits.isEmpty()) return hits;
            Map<String, Hit> candidates = new HashMap<>();
            for (Hit hit : hits) candidates.put(hit.id(), hit);
            List<Hit> equations = new ArrayList<>();
            List<Hit> lists = new ArrayList<>();
            for (Document document : documents) {
                Hit hit = candidates.get(document.id());
                if (hit == null) continue;
                switch (support(document.text())) {
                    case EQUATION -> equations.add(hit);
                    case LIST -> lists.add(hit);
                    case NONE -> { }
                }
            }
            return equations.isEmpty() ? lists : equations;
        }

        private enum Support { NONE, LIST, EQUATION }

        private Support support(String passage) {
            String text = Normalizer.normalize(passage, Normalizer.Form.NFKC);
            Matcher start = head.matcher(text);
            Support best = Support.NONE;
            while (start.find()) {
                String tail = text.substring(start.end()).replaceFirst("^:\\h*", "");
                String sentence = tail.split("[。!;\\r\\n]", 2)[0].strip();
                if (sentence.contains("?")) continue;
                String marker = start.group(1);
                if (marker.equals("=") && sentence.contains("+")) {
                    if (valid(sentence.split("\\+", -1))) return Support.EQUATION;
                    continue;
                }
                if (tail.startsWith("\n") || tail.startsWith("\r")) {
                    // A middle node of a flow diagram is not a heading for the remaining steps.
                    if (marker.isEmpty()) {
                        String prefix = text.substring(0, start.start()).strip();
                        if (!prefix.isEmpty() && !prefix.endsWith(subject + "的定义")
                                && !prefix.endsWith(subject + "的组成")) continue;
                    }
                    String[] labels = tail.lines().map(String::strip).filter(s -> !s.isEmpty())
                            .takeWhile(s -> LABEL.matcher(s).matches()).limit(count + 1).toArray(String[]::new);
                    if (valid(labels)) best = Support.LIST;
                } else if (sentence.contains("、") || sentence.contains("+") || sentence.endsWith("组成")
                        || marker.equals("包括") || marker.equals("包含")) {
                    Matcher end = END.matcher(sentence);
                    if (end.find()) {
                        if (end.group(1) != null && number(end.group(1)) != count) continue;
                        sentence = sentence.substring(0, end.start());
                    }
                    if (valid(ITEMS.split(sentence, -1))) best = Support.LIST;
                }
                // Slides can introduce an enumeration on the line after a bilingual title.
                if (tail.contains("(") && bilingualList(marker, tail)) best = Support.LIST;
            }
            return best;
        }

        private boolean bilingualList(String marker, String tail) {
            String body = tail.stripLeading();
            if (!marker.equals("包括") && !marker.equals("包含")) {
                int newline = body.indexOf('\n');
                if (newline < 0 || !body.substring(0, newline).strip().matches(".*(?<!不)(?:包括|包含):?")) return false;
                body = body.substring(newline + 1);
            }
            String[] labels = body.lines().map(String::strip).filter(s -> !s.isEmpty())
                    .map(BILINGUAL::matcher).takeWhile(Matcher::lookingAt).map(match -> match.group(1))
                    .limit(count + 1).toArray(String[]::new);
            return valid(labels);
        }

        private boolean valid(String[] items) {
            if (items.length != count) return false;
            Set<String> unique = new HashSet<>();
            for (String item : items) {
                String label = item.strip();
                if (!LABEL.matcher(label).matches() || !unique.add(label)) return false;
            }
            return true;
        }
    }

    // A split suffix ("光栅" + "化") can reach 50% coverage on its own. It
    // contributes to the score, but cannot by itself establish the topic.
    private QueryTopic topicFor(String query, Set<String> terms, SmartChineseAnalyzer analyzer) {
        boolean needsStem = terms.stream().anyMatch(WEAK_SUFFIXES::contains)
                && terms.stream().anyMatch(term -> HAN_WORD.matcher(term).matches());
        String normalized = Normalizer.normalize(query, Normalizer.Form.NFKC).strip();
        var groups = KEYWORD_BREAK.splitAsStream(FINAL_PUNCTUATION.matcher(normalized).replaceAll(""))
                .filter(group -> !group.isEmpty()).distinct().toList();
        var ordinary = new QueryTopic(needsStem, List.of(), terms.size());
        if (groups.size() < 2) return ordinary;

        // Only explicit lists of Chinese compounds. Questions, aliases, single
        // keywords and mixed identifiers keep their existing matching rules.
        for (String group : groups) {
            if (!HAN_WORD.matcher(group).matches()) return ordinary;
            List<String> words = tokenize(group, analyzer);
            if (words.size() < 2 || !String.join("", words).equals(group)
                    || words.stream().anyMatch(w -> !HAN_WORD.matcher(w).matches())) return ordinary;
        }
        return new QueryTopic(needsStem, groups, terms.size());
    }

    private record QueryTopic(boolean needsStem, List<String> compounds, int termCount) {
        boolean accepts(String text, Set<String> matched) {
            if (needsStem && WEAK_SUFFIXES.containsAll(matched)) return false;
            // All terms can occur in a paraphrase, e.g. 软件的测试 and 需求的分析.
            // Require a complete compound only for partial matches.
            if (compounds.isEmpty() || matched.size() == termCount) return true;
            // Slides may wrap a compound mid-word. Keep punctuation boundaries
            // so scattered pieces of different phrases cannot form a match.
            String compact = SPACE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("");
            return compounds.stream().anyMatch(compact::contains);
        }
    }

    // A paragraph saying which topics it omits cannot supply method evidence
    // just by naming them. Keep the original BM25 score and source text, and
    // recheck lexical support only when such a statement actually occurs.
    private boolean supportsMethod(String text, Set<String> queryTerms, Set<String> identifiers,
                                   SmartChineseAnalyzer analyzer, QueryTopic topic) {
        Matcher exclusions = SCOPE_EXCLUSION.matcher(text);
        if (!exclusions.find()) return true;
        // Mark boundaries only in this local evidence check, never in the source.
        exclusions.reset(SCOPE_BREAK.matcher(text).replaceAll("。$0"));
        // An unrelated omission should not change eligibility of other topics.
        boolean relevant = false;
        while (exclusions.find()) {
            if (tokenize(exclusions.group(1), analyzer, identifiers).stream().anyMatch(queryTerms::contains)) {
                relevant = true;
                break;
            }
        }
        if (!relevant) return true;
        String remaining = exclusions.replaceAll(" ");
        // Preserve PDF line wraps and headings, separating complete paragraphs.
        for (String paragraph : remaining.split("(?<=[。！？!?])\\s*\\n")) {
            if (!identifiers.isEmpty() && !identifierInventory(paragraph).containsAll(identifiers)) continue;
            Set<String> terms = new HashSet<>(tokenize(paragraph, analyzer, identifiers));
            terms.retainAll(queryTerms);
            if ((double) terms.size() / queryTerms.size() >= minimumCoverage && topic.accepts(paragraph, terms)) return true;
        }
        return false;
    }

    /**
     * Exact normalized identifiers in a query are mandatory in each candidate.
     * Ordinary English-only questions retain stemming; mixed Chinese/English
     * questions treat non-grammatical Latin words as explicitly named terms.
     * Only explicitly reviewed aliases are canonicalized. Unknown translations
     * may conservatively be missed, and presence still does not prove support.
     */
    Set<String> requiredIdentifiers(String query) {
        String normalized = CourseTerms.normalize(query, CourseTerms.ALL);
        // Replacing the only Chinese phrase must not make other Latin words in
        // the original mixed-language query lose their existing strictness.
        boolean hasChinese = Normalizer.normalize(query, Normalizer.Form.NFKC).codePoints()
                .anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
        // In an entirely uppercase English sentence, casing no longer signals
        // that each word is an acronym. Digits and technical punctuation still do.
        boolean uppercaseSentence = !hasChinese && normalized.chars().noneMatch(c -> c >= 'a' && c <= 'z')
                && ASCII_IDENTIFIER.matcher(normalized).results().count() >= 3;
        Set<String> required = new LinkedHashSet<>();
        Matcher matcher = ASCII_IDENTIFIER.matcher(normalized);
        while (matcher.find()) {
            String identifier = matcher.group();
            String lower = identifier.toLowerCase(Locale.ROOT);
            boolean explicit = CourseTerms.ALL.contains(lower)
                    || hasChinese || identifier.chars().anyMatch(Character::isDigit)
                    || identifier.matches(".*[./_+#-].*")
                    || identifier.matches(".*[a-z][A-Z].*")
                    || (!uppercaseSentence && identifier.equals(identifier.toUpperCase(Locale.ROOT)));
            if (explicit && !QUESTION_STOP_WORDS.contains(lower) && !ORDINARY_ENGLISH_WORDS.contains(lower)) {
                required.add(lower);
            }
        }
        Matcher versions = NAMED_VERSION.matcher(normalized);
        while (versions.find()) {
            if (CourseTerms.isQuantity(versions, normalized)) continue;
            String name = versions.group(1);
            String lower = name.toLowerCase(Locale.ROOT);
            if (!ORDINARY_ENGLISH_WORDS.contains(lower) && !QUESTION_STOP_WORDS.contains(lower)
                    && (hasChinese || Character.isUpperCase(name.charAt(0)))) {
                required.remove(lower);
                // In "Java v21" the version is part of java21, not a second mandatory name.
                required.remove(versions.group(2).toLowerCase(Locale.ROOT));
                required.add(lower + versions.group(2).toLowerCase(Locale.ROOT).replaceFirst("^v", ""));
            }
        }
        CourseTerms.addProcessorValues(normalized, required);
        return Set.copyOf(required);
    }

    private Set<String> identifierInventory(String text) {
        String normalized = CourseTerms.normalize(text, CourseTerms.ALL);
        Set<String> identifiers = new HashSet<>();
        Matcher matcher = ASCII_IDENTIFIER.matcher(normalized);
        while (matcher.find()) {
            String identifier = matcher.group().toLowerCase(Locale.ROOT);
            identifiers.add(identifier);
            // Only peel grammatical suffixes. CPU-Z and SHA-256 are indivisible names.
            if (identifier.indexOf('-') >= 0) {
                identifiers.add(ENGLISH_SUFFIX.matcher(identifier).replaceFirst(""));
            }
        }
        Matcher versions = NAMED_VERSION.matcher(normalized);
        while (versions.find()) {
            if (!CourseTerms.isQuantity(versions, normalized)) {
                identifiers.add((versions.group(1) + versions.group(2).replaceFirst("^[vV]", ""))
                        .toLowerCase(Locale.ROOT));
            }
        }
        CourseTerms.addProcessorValues(normalized, identifiers);
        return identifiers;
    }

    /** Returns analyzed terms with repetitions retained for document term frequency. */
    public List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        try (SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer()) {
            return tokenize(text, analyzer);
        }
    }

    private List<String> tokenize(String text, SmartChineseAnalyzer analyzer) {
        return tokenize(text, analyzer, CourseTerms.ALL);
    }

    private List<String> tokenize(String text, SmartChineseAnalyzer analyzer, Set<String> aliases) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = CourseTerms.normalize(text, aliases).toLowerCase(Locale.ROOT);
        List<String> terms = new ArrayList<>();
        try (TokenStream stream = analyzer.tokenStream("content", normalized)) {
            CharTermAttribute term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                String value = term.toString();
                if (value.codePoints().anyMatch(Character::isLetterOrDigit)
                        && !QUESTION_STOP_WORDS.contains(value)) {
                    terms.add(value);
                }
            }
            stream.end();
        } catch (IOException exception) {
            throw new IllegalStateException("中文分词失败", exception);
        }
        return List.copyOf(terms);
    }

    public record Document(String id, String text) {
    }

    public record Hit(String id, double score, double coverage) {
    }

    private record IndexedDocument(String id, Map<String, Integer> frequencies, int length, boolean eligible) {
    }
}
