package edu.campusai.rag;

import edu.campusai.rag.RagTypes.Source;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

/** All free text stays in-process. One question contributes to at most one displayed topic. */
@Component
final class TeachingTopics {
    static final int MIN_PEOPLE = 3;
    private static final int MAX_TOPICS = 8;
    private static final Pattern TERM = Pattern.compile("[\\p{IsHan}]{2,8}|[a-z]{2,16}");
    private static final Set<String> STOP = Set.of("学生", "老师", "同学", "请问", "能否", "知道", "理解", "这个",
            "那个", "联系", "意思", "问题", "课程", "课件", "资料", "详细", "需要", "定义", "帮助", "举例",
            "例子", "使用", "应用", "计算", "作用", "实现", "区别", "关系", "方法", "步骤", "不同", "原理",
            "the", "and", "for", "are", "this", "with", "how", "can", "mean");
    // These common course terms remain safe labels even when no corresponding handout exists.
    private static final List<String> CONCEPTS = List.of("需求分析", "需求变更", "验收标准", "验收测试", "软件测试",
            "用例图", "类图", "时序图", "状态图", "活动图", "白盒测试", "黑盒测试", "单元测试", "集成测试",
            "边界值", "等价类", "设计模式", "面向对象", "多态", "封装", "继承", "耦合", "内聚", "事务",
            "原子性", "一致性", "隔离性", "持久性", "数据库", "主键", "外键", "索引", "范式", "死锁",
            "进程", "线程", "分页", "缓存", "递归", "链表", "队列", "二叉树", "时间复杂度", "空间复杂度",
            "栈", "排序", "归并排序", "快速排序", "动态规划", "线性回归", "梯度下降", "注意力机制");
    private static final Pattern PROCEDURE = Pattern.compile("如何|怎么|怎样|步骤|计算|操作|实现|how", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPARE = Pattern.compile("区别|不同|比较|联系|差异|对比|区分|difference|versus", Pattern.CASE_INSENSITIVE);
    private final Bm25Engine words;

    TeachingTopics(Bm25Engine words) { this.words = words; }

    record Question(long person, String text, boolean missing, boolean changed, boolean negative) {}
    record Group(String title, String intent, int count, int people, int missing, int changed, int negative,
                 Source candidate) {}

    private Set<String> terms(String text) {
        Set<String> terms = new TreeSet<>();
        String normalized = CourseTerms.normalize(text, CourseTerms.ALL).toLowerCase(Locale.ROOT);
        for (String concept : CONCEPTS) {
            if (normalized.contains(concept)) terms.add(concept);
        }
        for (String term : words.tokenize(normalized)) {
            if (!STOP.contains(term) && TERM.matcher(term).matches()) terms.add(term);
        }
        return terms;
    }

    List<Group> group(List<Question> rows, List<Source> sources) {
        if (rows.stream().map(Question::person).distinct().count() < MIN_PEOPLE) return List.of();
        var docs = new LinkedHashMap<Source, Set<String>>();
        var vocabulary = new HashSet<String>();
        for (Source source : sources) {
            var tokens = terms(source.text());
            docs.put(source, tokens);
            vocabulary.addAll(tokens);
        }
        var index = new TreeMap<String, List<Question>>();
        for (Question question : rows) {
            for (String term : terms(question.text()).stream().limit(48).toList()) {
                index.computeIfAbsent(term, ignored -> new ArrayList<>()).add(question);
            }
        }
        // Rank shared subject words by breadth first. More specific concepts win ties.
        record Key(String word, long reach, int weight) {}
        List<Key> keys = new ArrayList<>();
        for (var entry : index.entrySet()) {
            if (entry.getValue().size() < MIN_PEOPLE) continue;
            String word = entry.getKey();
            long reach = entry.getValue().stream().map(Question::person).distinct().count();
            if (reach < MIN_PEOPLE) continue;
            int weight = CourseTerms.ALL.contains(word) || CONCEPTS.contains(word) ? 2 : vocabulary.contains(word) ? 1 : 0;
            keys.add(new Key(word, reach, weight));
        }
        keys.sort(Comparator.comparingLong(Key::reach).thenComparingInt(Key::weight)
                .thenComparingInt(k -> k.word().length()).reversed());
        Set<Question> used = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Group> groups = new ArrayList<>();
        for (Key key : keys) {
            List<Question> members = index.get(key.word()).stream().filter(q -> !used.contains(q)).toList();
            int people = (int) members.stream().map(Question::person).distinct().count();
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
            // Never reflect a free-form question fragment. Labels come from the course lexicon or live materials.
            String title = key.weight() == 0 ? "待核对主题 " + (groups.size() + 1)
                    : CourseTerms.ALL.contains(key.word()) ? key.word().toUpperCase(Locale.ROOT) : key.word();
            Source candidate = docs.entrySet().stream().filter(e -> e.getValue().contains(key.word()))
                    .max(Comparator.comparingInt(e -> e.getKey().text().length()
                            - e.getKey().text().toLowerCase(Locale.ROOT).replace(key.word(), "").length()))
                    .map(Map.Entry::getKey).orElse(null);
            groups.add(new Group(title, intent, members.size(), people, missing, changed, negative, candidate));
            if (groups.size() == MAX_TOPICS) break;
        }
        return groups;
    }
}
