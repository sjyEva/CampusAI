package edu.campusai.rag;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A literal check for common quantities, not a semantic or arithmetic verifier. */
final class ClaimQuantities {
    private ClaimQuantities() {}

    // Avoid digits embedded in names such as BM25. Keep scale and unit: 95, 95% and 95‰ differ.
    private static final Pattern QUANTITY = Pattern.compile(
            "(?<![0-9])(?<prefix>百分之)?"
            + "(?<number>[+-]?(?:(?:[0-9]{1,3}(?:,[0-9]{3})++|[0-9]++)(?:\\.[0-9]++)?|\\.[0-9]++)"
            + "(?:[eE][+-]?[0-9]++)?)"
            + "(?:\\h*+(?<unit>%|‰|(?:个)?百分点|万亿|亿|万|毫秒|微秒|秒钟?|分钟|小时|字节|(?:千|兆|吉)?赫兹|"
            + "(?:[kKMGT]?i?[bB](?:/s|ps)?|(?i:[kmgt]?hz)|ns|μs|µs|ms|s|min|h)(?![A-Za-z_])))?");

    private static final Pattern CLAUSE_BREAK = Pattern.compile("[，、。；;！？!?\\n]|而|(?<!不)但|\\.(?=\\s)|,(?![0-9]{3}(?:\\D|$))");
    private static final Pattern PROCESSOR = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_+-])(?:CPU|GPU)(?:(?![A-Za-z0-9_+-])|(?=\\d+(?:\\.\\d+)?[%‰]))");

    static boolean supported(String claim, String source, int start, int end) {
        Set<Quantity> required = quantities(claim, 0, claim.length());
        if (required.isEmpty()) return true;
        Set<Quantity> evidence = quantities(source, start, end);
        return required.stream().allMatch(value -> evidence.stream().anyMatch(value::matches));
    }

    private static Set<Quantity> quantities(String text, int start, int end) {
        // Scan the full chunk so a quote clipped to "5" within "-15%" cannot support 5.
        String folded = foldWidth(text);
        Matcher match = QUANTITY.matcher(folded);
        Matcher boundaries = CLAUSE_BREAK.matcher(folded);
        int clauseStart = 0;
        int clauseEnd = boundaries.find() ? boundaries.start() : folded.length();
        Set<Quantity> result = new HashSet<>();
        int lastClause = -1;
        String owner = null;
        while (match.find() && match.start() < end) {
            if (match.start() < start || match.end() > end) continue;
            // BM25 is an identifier, but the percentage in CPU95% is still a quantity.
            if (match.start() > 0 && match.group("unit") == null && match.group("prefix") == null) {
                char c = folded.charAt(match.start() - 1);
                if (c == '_' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z') continue;
            }
            while (clauseEnd < match.start()) {
                clauseStart = clauseEnd + 1;
                clauseEnd = boundaries.find() ? boundaries.start() : folded.length();
            }
            if (clauseStart != lastClause) {
                owner = processor(folded, clauseStart, clauseEnd);
                lastClause = clauseStart;
            }
            result.add(quantity(match, owner));
        }
        return result;
    }

    // If the clause explicitly names one processor, keep its value with that
    // processor. Do not guess an owner for pronouns or joint comparisons.
    private static String processor(String text, int start, int end) {
        String clause = CourseTerms.normalize(text.substring(start, end), Set.of("cpu", "gpu"));
        Matcher names = PROCESSOR.matcher(clause);
        String owner = null;
        while (names.find()) {
            String name = names.group();
            String current = name.equalsIgnoreCase("CPU") ? "cpu" : "gpu";
            if (owner != null && !current.equals(owner)) return null;
            owner = current;
        }
        return owner;
    }

    private static Quantity quantity(Matcher match, String processor) {
        String unit = match.group("unit");
        if (unit == null) unit = match.group("prefix") == null ? "" : "%";
        String canonical = switch (unit) {
            case "个百分点" -> "百分点";
            case "毫秒" -> "ms";
            case "微秒", "µs" -> "μs";
            case "秒", "秒钟" -> "s";
            case "分钟" -> "min";
            case "小时" -> "h";
            case "字节" -> "B";
            case "赫兹" -> "Hz";
            case "千赫兹" -> "kHz";
            case "兆赫兹" -> "MHz";
            case "吉赫兹" -> "GHz";
            default -> CourseTerms.canonicalUnit(unit);
        };
        BigDecimal value = new BigDecimal(match.group("number").replace(",", "")).stripTrailingZeros();
        return new Quantity(value, canonical, processor);
    }

    // One UTF-16 unit in, one out. The actual quote and highlighting offsets remain untouched.
    private static String foldWidth(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // A Chinese comma often separates two values (ports 80，443).
            if (c >= '！' && c <= '～' && c != '，') c -= 0xfee0;
            result.append(c == '−' ? '-' : c);
        }
        return result.toString();
    }

    private record Quantity(BigDecimal value, String unit, String processor) {
        boolean matches(Quantity source) {
            return value.equals(source.value) && unit.equals(source.unit)
                    && (processor == null || source.processor == null || processor.equals(source.processor));
        }
    }
}
