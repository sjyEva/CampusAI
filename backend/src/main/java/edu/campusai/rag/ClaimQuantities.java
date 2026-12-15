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
            + "(?:\\h*+(?<unit>%|‰|(?:个)?百分点|万亿|亿|万|毫秒|微秒|秒钟?|分钟|小时|字节|"
            + "(?:[kKMGT]?i?[bB](?:/s|ps)?|[kMGT]?Hz|ns|μs|µs|ms|s|min|h)(?![A-Za-z_])))?");

    static boolean supported(String claim, String source, int start, int end) {
        Set<Quantity> required = quantities(claim, 0, claim.length());
        return required.isEmpty() || quantities(source, start, end).containsAll(required);
    }

    private static Set<Quantity> quantities(String text, int start, int end) {
        // Scan the full chunk so a quote clipped to "5" within "-15%" cannot support 5.
        String folded = foldWidth(text);
        Matcher match = QUANTITY.matcher(folded);
        Set<Quantity> result = new HashSet<>();
        while (match.find() && match.start() < end) {
            if (match.start() < start || match.end() > end) continue;
            // BM25 is an identifier, but the percentage in CPU95% is still a quantity.
            if (match.start() > 0 && match.group("unit") == null && match.group("prefix") == null) {
                char c = folded.charAt(match.start() - 1);
                if (c == '_' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z') continue;
            }
            result.add(quantity(match));
        }
        return result;
    }

    private static Quantity quantity(Matcher match) {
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
            default -> unit;
        };
        BigDecimal value = new BigDecimal(match.group("number").replace(",", "")).stripTrailingZeros();
        return new Quantity(value, canonical);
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

    private record Quantity(BigDecimal value, String unit) {}
}
