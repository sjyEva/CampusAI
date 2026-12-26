package edu.campusai.rag;

import edu.campusai.rag.RagTypes.Source;
import edu.campusai.rag.TermExtractor.Term;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Request-local search copies only. No synthetic terms go to citations, prompts, or stored text. */
final class TermMatches {
    static final TermMatches EMPTY = new TermMatches(Map.of());
    private final Map<String, List<Term>> files;
    private final Set<String> ambiguous = new HashSet<>();

    TermMatches(Map<String, List<Term>> files) {
        this.files = files;
        Map<String, Term> meanings = new HashMap<>();
        for (List<Term> terms : files.values()) {
            for (Term t : terms) {
                for (String key : keys(t)) {
                    Term old = meanings.putIfAbsent(key, t);
                    if (old != null && !keys(old).equals(keys(t))) ambiguous.add(key);
                }
            }
        }
    }

    private static List<String> keys(Term t) {
        return List.of(t.abbreviation(), t.chinese(), t.english().toLowerCase(Locale.ROOT));
    }

    // Keep identifiers such as CNN-v2, CNN2, MC/DC and 1.CNN distinct.
    private static Pattern spelling(Term t) {
        String english = Pattern.quote(t.english()).replace(" ", "\\E[\\h-]++\\Q");
        return Pattern.compile(Pattern.quote(t.chinese()) + "|(?i)(?<![a-z0-9_+#./-])(?:"
                + english + "|" + Pattern.quote(t.abbreviation()) + ")(?![a-z0-9_+#/-]|\\.[a-z0-9])");
    }

    private record Substitution(Pattern spellings, String queryText) {}

    List<Bm25Engine.Document> documents(List<Source> sources, String question) {
        String query = Normalizer.normalize(question, Normalizer.Form.NFKC);
        Map<String, List<Substitution>> active = new HashMap<>();
        for (var file : files.entrySet()) {
            for (Term t : file.getValue()) {
                if (keys(t).stream().anyMatch(ambiguous::contains)) continue;
                Pattern forms = spelling(t);
                Matcher match = forms.matcher(query);
                if (match.find()) {
                    active.computeIfAbsent(file.getKey(), k -> new ArrayList<>())
                            .add(new Substitution(forms, match.group()));
                }
            }
        }
        // Replace only original spans. One model output cannot trigger another substitution.
        return sources.stream().map(s -> new Bm25Engine.Document(s.chunkId(),
                rewrite(s.text(), active.get(s.materialId())))).toList();
    }

    private record Span(int start, int end, String replacement) {}

    private static String rewrite(String original, List<Substitution> changes) {
        if (changes == null) return original;
        String text = Normalizer.normalize(original, Normalizer.Form.NFKC);
        List<Span> spans = new ArrayList<>();
        for (Substitution change : changes) {
            Matcher m = change.spellings().matcher(text);
            while (m.find()) spans.add(new Span(m.start(), m.end(), change.queryText()));
        }
        if (spans.isEmpty()) return original;
        spans.sort(Comparator.comparingInt(Span::start).thenComparing(Span::end, Comparator.reverseOrder()));
        StringBuilder out = new StringBuilder();
        int pos = 0;
        for (Span span : spans) {
            if (span.start() < pos) continue;
            out.append(text, pos, span.start()).append(' ').append(span.replacement()).append(' ');
            pos = span.end();
        }
        return out.append(text, pos, text.length()).toString();
    }
}
