package edu.campusai.rag;

import edu.campusai.rag.RagTypes.Source;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Only approved subject names, aggregate counts and published file locations leave this class. */
final class TeachingTopics {
    private TeachingTopics() {}

    static final int MIN_PEOPLE = 3;
    private static final int MAX_TOPICS = 8;
    private static final List<String> CONCEPTS = List.of(
            "需求分析", "需求变更", "需求获取", "功能需求", "非功能需求", "需求规格说明书", "用例规约", "验收标准",
            "用例图", "类图", "时序图", "顺序图", "状态图", "活动图", "软件架构", "软件设计", "软件测试",
            "白盒测试", "黑盒测试", "单元测试", "集成测试", "系统测试", "验收测试", "回归测试", "测试用例",
            "边界值", "等价类", "设计模式", "面向对象", "多态", "封装", "继承", "耦合", "内聚",
            "瀑布模型", "螺旋模型", "敏捷开发", "软件生命周期", "版本控制", "持续集成",
            "事务", "原子性", "一致性", "隔离性", "持久性", "数据库", "主键", "外键", "索引", "范式", "死锁",
            "进程", "线程", "分页", "缓存", "递归", "链表", "队列", "二叉树", "时间复杂度", "空间复杂度",
            "栈", "排序", "归并排序", "快速排序", "动态规划", "线性回归", "梯度下降", "注意力机制");
    // Longest at each position: a mention of 非功能需求 alone must never count towards 功能需求.
    private static final Pattern CONCEPT = Pattern.compile(CONCEPTS.stream()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .map(Pattern::quote).collect(Collectors.joining("|")));
    private static final Pattern ALIAS = Pattern.compile("(?<![a-z0-9_])(?:"
            + String.join("|", CourseTerms.ALL) + ")(?![a-z0-9_])", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROCEDURE = Pattern.compile("如何|怎么|怎样|步骤|计算|操作|实现|how", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPARE = Pattern.compile("区别|不同|比较|联系|差异|对比|区分|difference|versus", Pattern.CASE_INSENSITIVE);

    record Question(long person, String text, boolean missing, boolean changed, boolean negative) {}
    record Candidate(String filename, int version, Integer page, Integer slide, Integer paragraph,
                     Integer paragraphEnd, String sheet, String cellRange) {}
    record Topic(String title, String intent, int count, int people, int missing, int changed, int negative,
                 Candidate candidate, String activity) {}

    private static Set<String> terms(String text) {
        // Never use a token from a question or a handout as a new label, even if several students shared it.
        String normalized = CourseTerms.normalize(text, CourseTerms.ALL);
        var terms = new HashSet<String>();
        var concepts = CONCEPT.matcher(normalized);
        while (concepts.find()) terms.add(concepts.group());
        var aliases = ALIAS.matcher(normalized);
        while (aliases.find()) terms.add(aliases.group().toUpperCase(Locale.ROOT));
        return terms;
    }

    static List<Topic> group(List<Question> rows, List<Source> sources) {
        record Location(Set<String> terms, Candidate candidate) {}
        var locations = new ArrayList<Location>();
        for (var source : sources) {
            var position = new Candidate(source.filename(), source.version(), source.pageNumber(), source.slideNumber(),
                    source.paragraphStart(), source.paragraphEnd(), source.sheetName(), source.cellRange());
            locations.add(new Location(terms(source.text()), position));
        }
        var index = new HashMap<List<String>, List<Question>>();
        for (Question row : rows) {
            var terms = terms(row.text());
            for (String term : terms) index.computeIfAbsent(List.of(term), k -> new ArrayList<>()).add(row);
            // Count a pair only when the same students explicitly compared these two terms.
            if (terms.size() == 2 && COMPARE.matcher(row.text()).find()) {
                var pair = terms.stream().sorted().toList();
                index.computeIfAbsent(pair, k -> new ArrayList<>()).add(row);
            }
        }

        // Reserve qualifying comparisons before grouping individual subjects. Count each question once.
        record Key(List<String> words, int people) {
            String title() { return String.join(" 与 ", words); }
        }
        var keys = index.entrySet().stream().map(e -> new Key(e.getKey(), people(e.getValue())))
                .filter(k -> k.people() >= MIN_PEOPLE)
                .sorted(Comparator.comparingInt((Key k) -> k.words().size()).thenComparingInt(Key::people)
                        .thenComparingInt(k -> k.title().length()).reversed().thenComparing(Key::title)).toList();
        Set<Question> used = Collections.newSetFromMap(new IdentityHashMap<>());
        var result = new ArrayList<Topic>();
        for (var key : keys) {
            var members = index.get(key.words()).stream().filter(q -> !used.contains(q)).toList();
            int people = people(members);
            if (people < MIN_PEOPLE) continue;
            used.addAll(members);
            int missing = 0, changed = 0, negative = 0, compare = 0, procedure = 0;
            for (Question q : members) {
                if (q.missing()) missing++;
                if (q.changed()) changed++;
                if (q.negative()) negative++;
                if (COMPARE.matcher(q.text()).find()) compare++;
                else if (PROCEDURE.matcher(q.text()).find()) procedure++;
            }
            String intent = compare * 2 >= members.size() ? "辨析" : procedure * 2 >= members.size() ? "方法" : "概念";
            String activity = switch (intent) {
                case "辨析" -> "并排给出两个容易混淆的例子，让学生指出判断依据，再换一个反例验证。";
                case "方法" -> "先示范一个完整步骤，再隐去关键一步，让学生独立补全并说明理由。";
                default -> "请学生先用一句话解释核心概念，再举一个不符合定义的反例。";
            };
            Candidate candidate = locations.stream().filter(loc -> loc.terms().containsAll(key.words()))
                    .map(Location::candidate).findFirst().orElse(null);
            result.add(new Topic(key.title(), intent, members.size(), people, missing, changed, negative,
                    candidate, activity));
            if (result.size() == MAX_TOPICS) break;
        }
        return result;
    }

    private static int people(List<Question> questions) {
        return (int) questions.stream().map(Question::person).distinct().count();
    }
}
