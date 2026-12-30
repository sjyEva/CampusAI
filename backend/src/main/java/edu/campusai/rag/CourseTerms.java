package edu.campusai.rag;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Explicit course vocabulary. Only the searchable copy changes, never source text or offsets. */
final class CourseTerms {
    private CourseTerms() {}

    private static final Map<String, Pattern> TERMS = Map.ofEntries(
            Map.entry("cpu", name("中央处理器", "central processing unit")),
            Map.entry("gpu", name("图形处理器", "graphics processing unit")),
            Map.entry("alu", name("算术逻辑单元", "arithmetic logic unit")),
            Map.entry("mmu", name("内存管理单元", "memory management unit")),
            Map.entry("ram", name("随机(?:存取)?存储器", "random access memory")),
            Map.entry("rom", name("只读存储器", "read only memory")),
            Map.entry("dbms", name("数据库管理系统", "database management system")),
            Map.entry("uml", name("统一建模语言", "unified modeling language")),
            Map.entry("srs", name("软件需求规格说明书", "software requirements specification")),
            Map.entry("rag", name("检索增强生成", "retrieval augmented generation")),
            Map.entry("dfd", name("数据流图", "data flow diagram")),
            Map.entry("ooa", name("面向对象分析", "object oriented analysis")));

    static final Set<String> ALL = TERMS.keySet();

    private static Pattern name(String chinese, String english) {
        return Pattern.compile(chinese + "|(?i)(?<![a-z0-9_+#-])"
                + english.replace(" ", "[\\s-]++") + "(?![a-z0-9_+#-])");
    }

    // CPU/GPU and RAM/ROM are lists, whereas MC/DC and TCP/IP are single identifiers.
    private static final Pattern HARDWARE_PAIR = Pattern.compile(
            "(?i)(?<![a-z0-9_+#./-])(CPU|GPU|RAM|ROM)\\h*/\\h*(CPU|GPU|RAM|ROM)(?![a-z0-9_+#/-]|\\.[a-z0-9])");

    static String normalize(String text, Set<String> active) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replace('\u2010', '-');
        // For a partial query such as 软件需求, keep the words inside 软件需求规格说明书.
        for (var term : TERMS.entrySet()) {
            if (active.contains(term.getKey())) {
                normalized = term.getValue().matcher(normalized)
                        .replaceAll(" " + term.getKey().toUpperCase(Locale.ROOT) + " ");
            }
        }
        return normalized.indexOf('/') < 0 ? normalized : HARDWARE_PAIR.matcher(normalized).replaceAll("$1 $2");
    }

    // Do not turn "CPU 2 级缓存" into a version called CPU2. Keep the quantity
    // bound to the processor so changing the level or the unit cannot pass.
    private static final String UNIT = "(?:个|级|核|位|路|线程|块|台|倍|层|次|毫秒|秒|字节|"
            + "(?:(?i:[kmgt]i?)[Bb]|(?i:[kmgt]?hz)|ms|μs|ns|s)(?![a-zA-Z])|%)";
    private static final Pattern MEASURE_WORD = Pattern.compile("\\h*" + UNIT);
    private static final Pattern PROCESSOR_VALUE = Pattern.compile(
            "(?<![A-Za-z0-9_+#-])(?i:(cpu|gpu))(?![A-Za-z0-9_+#-])"
                    + "\\h*(?:的)?(?:主频|显存|频率|容量)?(?:为|是|有|含有|配有|配备|支持|包含|使用|拥有)?\\h*"
                    + "(\\d+(?:\\.\\d+)?)\\h*(" + UNIT + ")");

    static boolean isQuantity(Matcher version, String text) {
        return Character.isDigit(version.group(2).charAt(0))
                && MEASURE_WORD.matcher(text).region(version.end(), text.length()).lookingAt();
    }

    // Keep the SI prefixes in MHz (mega) and mHz (milli) distinct.
    static String canonicalUnit(String unit) {
        if (!unit.toLowerCase(Locale.ROOT).endsWith("hz")) return unit;
        if (unit.length() == 2) return "Hz";
        return switch (unit.charAt(0)) {
            case 'k', 'K' -> "kHz";
            case 'g', 'G' -> "GHz";
            case 't', 'T' -> "THz";
            default -> unit.charAt(0) + "Hz";
        };
    }

    static void addProcessorValues(String normalized, Set<String> identifiers) {
        Matcher m = PROCESSOR_VALUE.matcher(normalized);
        while (m.find()) {
            String unit = m.group(3);
            // Frequency is commonly typed in lowercase. Keep B (bytes) distinct from b (bits).
            String key = canonicalUnit(unit);
            identifiers.add(m.group(1).toLowerCase(Locale.ROOT) + ":" + m.group(2) + key);
            // Keep the compact "2GB" and spaced "2 GB" inventory consistent.
            if (Character.isLetter(unit.charAt(0))) identifiers.add(unit.toLowerCase(Locale.ROOT));
        }
    }
}
