package edu.campusai.rag;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Narrow lexical checks for two explicit requests: a default setting and an
 * observed percentage. Passing a check is not semantic proof of an answer.
 * Ordinary concept, method and document-coverage questions are left to retrieval.
 * Facts cannot be assembled from unrelated clauses, and omitted dates, aliases,
 * tables or cross-sentence references are deliberately not inferred.
 */
public final class CandidateEvidenceConstraints {
    private CandidateEvidenceConstraints() { }

    private static final Pattern DEFAULT = Pattern.compile("默认|缺省|出厂(?:设置|配置)");
    private static final Pattern OBSERVATION = Pattern.compile(
            "实测|测得|测量结果|观测|实际(?:测量|测试|统计)?|统计结果|实验结果|测试结果");
    // A Chinese word ending in 率 is not necessarily a percentage: frequency,
    // power, sampling rate and frame rate have other units. Only explicit ratio
    // wording and common fractional measures opt into this percentage check.
    private static final Pattern RATIO = Pattern.compile(
            "百分比|百分率|百分之|占比|比例|%|(?:命中|覆盖|正确|错误|成功|失败|通过|准确|召回|利用|使用|占用|丢包)率");
    private static final Pattern VALUE_REQUEST = Pattern.compile("多少|几|数值|百分比|百分率|占比|比例|是什么");
    private static final Pattern CONCEPT = Pattern.compile(
            "^(?:什么是|何为)|(?:含义|定义|概念|作用|意义)(?:是?什么|如何|[？?]?$)");
    private static final Pattern DOCUMENT_COVERAGE = Pattern.compile(
            "(?:是否|有没有|有无).{0,12}(?:提及|提到|说明|给出|介绍|记录|涉及|包含)|"
                    + "(?:提及|提到|说明|给出|介绍|记录|涉及|包含).{0,12}(?:了吗|过吗|没有)");
    private static final Pattern METHOD = Pattern.compile(
            "(?:如何|怎么|怎样).{0,16}(?:计算|测量|统计|配置|设置)|"
                    + "(?:计算|测量|统计|配置|设置).{0,10}(?:方法|公式|步骤)|"
                    + "(?:方法|公式|步骤)(?:是什么|有哪些|如何)");
    private static final Pattern PERIOD = Pattern.compile(
            "(?<!\\d)(?:19|20)\\d{2}年(?:[0-9]{1,2}月)?(?:[0-9]{1,2}日)?|"
                    + "第[一二三四1234]季度|[上下]半年|[上下]学期|本学期|这学期|本季度|上季度|"
                    + "本月|上月|今年|去年|本年度|上年度|(?:近|过去|最近)[一二三四五六七八九十0-9]+(?:天|月|年)");
    private static final Pattern PERCENTAGE = Pattern.compile(
            "(?<![0-9.])\\d+(?:\\.\\d+)?\\s*%|百分之[零〇一二三四五六七八九十百点0-9.]+");
    private static final Pattern NON_FACT = Pattern.compile(
            "假设|假定|设想|示例|举例|例如|比如|如果|若|仅供|可能|建议|推荐|目标|预期|"
                    + "并非|不是|不等于|不代表|不能|不可|不应|不作为|不算|非默认|"
                    + "没有|尚未|无法|未达(?:到)?|未(?:给出|说明|配置|设置|记录|测量|统计|进行)");
    private static final Pattern FORMULA = Pattern.compile(
            "公式|计算方法|计算方式|定义为|除以|乘以|统计方法");
    private static final Pattern DEFAULT_VALUE = Pattern.compile(
            "(?:默认|缺省|出厂设置|出厂配置)[^，,。；;！？!?\\n]{0,24}?"
                    + "(?:设为|设置为|配置为|取值为|为|是|采用|使用)\\s*([^，,。；;！？!?\\n]+)|"
                    + "(?:默认|缺省)(?:不启用|不开启|开启|关闭|启用|禁用|打开)");
    private static final Pattern NON_VALUE = Pattern.compile(
            "^(?:可以|可配置|可调整|能够|由|根据|取决于|需要|重要|变量|相关|未知|未定|待定|"
                    + "(?:一种|一个)?(?:可配置的?)?(?:参数|设置项|配置项))");
    private static final Pattern DEFAULT_DEFINITION = Pattern.compile(
            "(?:未|没有)(?:主动|显式)?(?:配置|设置|指定|赋值).{0,12}(?:采用|使用)");
    private static final Set<String> NON_SUBJECT_TERMS = Set.of(
            "本", "该", "这", "这个", "一", "门", "课程", "课件", "资料", "材料", "文档", "本课",
            "中", "内", "上", "下", "在", "了", "的", "和", "与", "及", "并", "向", "到", "得",
            "请", "问", "什么", "多少", "几", "哪", "哪个", "如何", "怎样", "怎么", "是否", "吗", "呢",
            "默认", "缺省", "出厂", "设置", "配置", "采用", "使用", "值", "数值", "取值", "实际",
            "实测", "测量", "观测", "结果", "统计", "测试", "实验", "为", "是", "有", "达到", "达",
            "百分比", "百分率", "比例", "占比", "百分", "之", "年", "月", "日",
            "通常", "一般", "究竟", "到底", "具体", "本次", "这次", "一个", "一种");

    static boolean asksAboutCoverage(String query) {
        return DOCUMENT_COVERAGE.matcher(query).find();
    }

    /** The tokenizer may be request-scoped; do not retain this object past that request. */
    public static Requirement forQuery(String question, Function<String, List<String>> tokenizer) {
        Objects.requireNonNull(tokenizer, "tokenizer");
        String query = normalize(question);
        if (asksAboutCoverage(query) || METHOD.matcher(query).find()
                || CONCEPT.matcher(query).find()) {
            return new Requirement(Kind.NONE, Set.of(), Set.of(), tokenizer);
        }
        Set<String> periods = new LinkedHashSet<>();
        PERIOD.matcher(query).results().forEach(match -> periods.add(match.group()));
        Kind kind = DEFAULT.matcher(query).find() ? Kind.DEFAULT_SETTING
                : RATIO.matcher(query).find() && VALUE_REQUEST.matcher(query).find()
                && (OBSERVATION.matcher(query).find() || !periods.isEmpty())
                ? Kind.OBSERVED_PERCENTAGE : Kind.NONE;
        if (kind == Kind.NONE) return new Requirement(kind, Set.of(), Set.of(), tokenizer);

        String topic = PERIOD.matcher(query).replaceAll(" ");
        topic = DEFAULT.matcher(topic).replaceAll(" ");
        topic = OBSERVATION.matcher(topic).replaceAll(" ");
        // Keep specific measure names (e.g. cache hit rate) as subject anchors.
        topic = topic.replaceAll("百分比|百分率|占比|比例|数值", " ");
        Set<String> terms = new LinkedHashSet<>(tokenizer.apply(topic));
        terms.removeIf(term -> NON_SUBJECT_TERMS.contains(term)
                || term.codePoints().noneMatch(Character::isLetter));
        return new Requirement(kind, Set.copyOf(terms), Set.copyOf(periods), tokenizer);
    }

    private enum Kind { NONE, DEFAULT_SETTING, OBSERVED_PERCENTAGE }

    public static final class Requirement {
        private final Kind kind;
        private final Set<String> subjectTerms;
        private final Set<String> periods;
        private final Function<String, List<String>> tokenizer;

        private Requirement(Kind kind, Set<String> subjectTerms, Set<String> periods,
                            Function<String, List<String>> tokenizer) {
            this.kind = kind;
            this.subjectTerms = subjectTerms;
            this.periods = periods;
            this.tokenizer = tokenizer;
        }

        public boolean active() { return kind != Kind.NONE; }

        public Decision evaluate(String candidateText) {
            if (!active()) return new Decision(true, "not_applicable");
            if (subjectTerms.isEmpty()) return new Decision(false, "missing_subject_anchor");
            // Keep punctuation and explicit conjunction boundaries: a default
            // or number from the next subject must not satisfy this request.
            for (String clause : normalize(candidateText).split("[，,。；;！？!?\\n]+|而且|并且|但是|然而|而|但")) {
                if (NON_FACT.matcher(clause).find() || periods.stream().anyMatch(p -> !clause.contains(p))) continue;
                if (!new LinkedHashSet<>(tokenizer.apply(clause)).containsAll(subjectTerms)) continue;
                if (kind == Kind.DEFAULT_SETTING && hasDefaultValue(clause)) {
                    return new Decision(true, "same_context_default_setting");
                }
                if (kind == Kind.OBSERVED_PERCENTAGE && OBSERVATION.matcher(clause).find()
                        && PERCENTAGE.matcher(clause).find() && !FORMULA.matcher(clause).find()) {
                    return new Decision(true, "same_context_observed_percentage");
                }
            }
            return new Decision(false, kind == Kind.DEFAULT_SETTING
                    ? "missing_same_context_default_setting" : "missing_same_context_observed_percentage");
        }
    }

    private static boolean hasDefaultValue(String clause) {
        if (DEFAULT_DEFINITION.matcher(clause).find()) return false;
        var matcher = DEFAULT_VALUE.matcher(clause);
        while (matcher.find()) {
            String value = matcher.group(1);
            if (value == null || (!value.isBlank() && !NON_VALUE.matcher(value.strip()).find())) return true;
        }
        return false;
    }

    public record Decision(boolean accepted, String reason) { }

    private static String normalize(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[\\t\\r ]+", " ")
                .replaceAll("(?<=[0-9]) +(?=[年月日])", "")
                .replaceAll("(?<=[年月]) +(?=[0-9])", "");
    }
}
