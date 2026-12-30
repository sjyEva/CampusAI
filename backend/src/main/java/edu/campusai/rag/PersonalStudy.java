package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseRepository;
import edu.campusai.practice.CoursePractice;
import edu.campusai.practice.CoursePractice.Item;
import edu.campusai.practice.CoursePractice.Wrong;
import edu.campusai.rag.RagTypes.Source;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Read-only study suggestions. Only submitted snapshots supply questions and answer keys. */
@Service
public class PersonalStudy {
    public record Plan(String status, List<Day> days, String advice) {}
    public record Day(int day, List<Task> tasks) {}
    public record Task(String title, int minutes, String reason, Long chapterId) {}
    public record Mistakes(String status, List<Prompt> items) {}
    public record Prompt(String key, String prompt) {}
    public record Analysis(String status, String prompt, String selected, String correct, String analysis,
                           String suggestion, Source source, String quote) {}

    private final CourseRepository courses;
    private final CoursePractice practice;
    private final RagRepository materials;
    private final Bm25Engine engine;
    private final ModelGateway model;
    private final MaterialTerms vocabulary;

    public PersonalStudy(CourseRepository courses, CoursePractice practice, RagRepository materials,
                         Bm25Engine engine, ModelGateway model, MaterialTerms vocabulary) {
        this.vocabulary = vocabulary;
        this.courses = courses;
        this.practice = practice;
        this.materials = materials;
        this.engine = engine;
        this.model = model;
    }

    public Plan plan(Account account, long courseId, int days, int minutesPerDay, String goal) {
        return plan(account, courseId, days, minutesPerDay, goal, StudyMemory.Snapshot.OFF);
    }

    Plan plan(Account account, long courseId, int days, int minutesPerDay, String goal, StudyMemory.Snapshot memory) {
        if (!"student".equals(account.role())) throw new RagException(403, "需要学生身份");
        if (days < 1 || days > 14 || minutesPerDay < 10 || minutesPerDay > 240
                || goal == null || goal.length() > 100) throw new RagException(400, "复习天数、时长或目标无效");
        if (goal.isBlank()) goal = memory.first("goal");
        var chapters = courses.findVisibleChapters(account, courseId)
                .orElseThrow(() -> new RagException(404, "课程不可见"));
        var topics = new LinkedHashMap<Long, Topic>();
        var byTitle = new HashMap<String, List<Long>>();
        Set<String> keywords = new HashSet<>(engine.tokenize(goal));
        for (var chapter : chapters) {
            var topic = new Topic(chapter.id(), chapter.title());
            topic.match(keywords, chapter.title());
            topic.remember(memory, chapter.title());
            topics.put(chapter.id(), topic);
            byTitle.computeIfAbsent(chapter.title(), ignored -> new ArrayList<>()).add(chapter.id());
        }
        var general = new Topic(null, "全课综合");
        for (var material : materials.list(courseId, false)) {
            var topic = topics.getOrDefault(material.chapterId(), general);
            topic.files++;
            topic.match(keywords, material.filename());
            topic.remember(memory, material.filename());
        }
        // The history is newest first. Count each question once, exactly as in CoursePractice.wrong.
        var seen = new HashSet<String>();
        for (var attempt : practice.history(account, courseId)) {
            for (var item : attempt.items()) {
                if (!seen.add(item.id())) continue;
                Long id = attempt.chapterId();
                // Whole-course snapshots have only chapter titles. Never guess between identical titles.
                if (id == null && item.chapterTitles().size() == 1) {
                    var ids = byTitle.getOrDefault(item.chapterTitles().get(0), List.of());
                    if (ids.size() == 1) id = ids.get(0);
                }
                var topic = topics.getOrDefault(id, general);
                topic.answered++;
                if (!item.isCorrect()) topic.errors++;
                topic.match(keywords, item.prompt());
                topic.remember(memory, item.prompt());
            }
        }
        if (general.files > 0 || general.answered > 0) topics.put(null, general);
        if (topics.isEmpty()) return new Plan("no_evidence", List.of(), "课程暂无章节、已发布资料或练习记录，暂时无法安排复习。");

        // Stable ties retain syllabus order. Revisit covered chapters only after a full rotation.
        var ranked = topics.values().stream()
                .sorted(Comparator.comparing((Topic topic) -> !topic.matchesGoal)
                        .thenComparing(topic -> !topic.needsReview)
                        .thenComparingInt(topic -> -topic.errors)
                        .thenComparingInt(topic -> topic.answered))
                .toList();
        int blocks = (minutesPerDay + 34) / 35;
        var schedule = new ArrayList<Day>();
        for (int day = 1; day <= days; day++) {
            var tasks = new ArrayList<Task>();
            for (int i = 0; i < blocks; i++) {
                int slot = (day - 1) * blocks + i;
                int minutes = minutesPerDay / blocks + (i < minutesPerDay % blocks ? 1 : 0);
                tasks.add(ranked.get(slot % ranked.size()).task(minutes, slot / ranked.size()));
            }
            schedule.add(new Day(day, tasks));
        }
        String advice = goal.isBlank() ? "" : "本轮目标「" + goal.strip() + "」。";
        advice += "先复习「" + ranked.get(0).title + "」，每天结束时记下仍说不清的地方。提交新练习后可重新安排。";
        if (blocks * days < ranked.size()) advice += "本轮安排了 " + (blocks * days) + " 个主题，共 " + ranked.size() + " 个。";
        if (!memory.difficulties().isEmpty()) {
            advice += " 先尝试独立解释或重做「" + memory.difficulties().get(0).text() + "」。";
        }
        if (!memory.first("exam").isBlank()) advice += " 考试日期为 " + memory.first("exam") + "。";
        return new Plan("personalized", schedule, advice);
    }

    private static final class Topic {
        final Long id;
        final String title;
        boolean matchesGoal;
        boolean needsReview;

        void remember(StudyMemory.Snapshot memory, String context) {
            if (needsReview || !memory.enabled()) return;
            needsReview = memory.difficulties().stream().anyMatch(i -> i.chapterId() != null
                    ? i.chapterId().equals(id) : StudyMemory.related(context, i.text()));
        }
        int files;
        int answered;
        int errors;

        Topic(Long id, String title) {
            this.id = id;
            this.title = title;
        }

        void match(Set<String> keywords, String text) {
            if (matchesGoal || keywords.isEmpty()) return;
            String normalized = text.toLowerCase(Locale.ROOT);
            matchesGoal = keywords.stream().anyMatch(normalized::contains);
        }

        Task task(int minutes, int pass) {
            String reason = matchesGoal ? "与复习目标相关。" : "";
            if (needsReview) reason += "你记录过相关难点，建议先独立验证。";
            reason += answered == 0 ? "尚无作答记录。" : "按每题最近一次作答，" + answered + " 题中答错 " + errors + " 题。";
            String action;
            if (pass == 0 && errors > 0) {
                action = "重做错题";
                reason += "遮住答案重做，写下原选项不成立的条件。";
            } else if (pass == 0 && files > 0) {
                action = "梳理要点";
                reason += "从已发布的 " + files + " 份资料中找出关键定义，给每个定义配一个例子。";
            } else if (pass % 3 == 1) {
                action = "闭卷回忆";
                reason += "合上笔记复述要点，再核对遗漏的条件。";
            } else if (pass % 3 == 2) {
                action = "举例辨析";
                reason += "给同一个概念各写一个正例和反例，指出区别。";
            } else {
                action = "自测与订正";
                reason += "围绕最不熟悉的概念自拟一道题，独立作答后核对。";
            }
            return new Task(title + " · " + action, minutes, reason, id);
        }
    }

    public Mistakes mistakes(Account account, long courseId) {
        var items = practice.wrong(account, courseId).stream()
                .map(wrong -> new Prompt(wrong.key(), wrong.item().prompt())).toList();
        return new Mistakes(items.isEmpty() ? "no_evidence" : "personalized", items);
    }

    public Analysis mistake(Account account, long courseId, String key) {
        // CoursePractice checks role and current enrollment and restricts snapshots to the account.
        Wrong wrong = practice.wrong(account, courseId).stream().filter(w -> w.key().equals(key)).findFirst()
                .orElseThrow(() -> new RagException(404, "当前错题中没有这道题"));
        Item item = wrong.item();
        String selected = item.options().get(item.selected());
        String correct = item.options().get(item.correct());
        String suggestion = suggestion(item);
        String explanation = item.explanation();
        if (explanation == null || explanation.isBlank()) explanation = "题库未附解析，请对照两个选项核对题干中的限制条件。";
        List<Source> sources = retrieve(courseId, item.prompt(), correct);
        ModelGateway.Generation result = null;
        if (!sources.isEmpty()) {
            checkSources(courseId, sources);
            String question = "用一句话指出区分两个选项的课程依据，不推测答题者心理。题干：" + item.prompt()
                    + "\n所选项：" + selected + "\n正确项：" + correct;
            result = model.generate(question, sources.stream()
                    .map(source -> new ModelGateway.ModelEvidence(source.chunkId(), source.text())).toList());
        }
        // A retry can supersede the submitted snapshot even when retrieval finds no material.
        if (!practice.wrong(account, courseId).contains(wrong)) {
            throw new RagException(409, "作答记录已更新，请刷新错题");
        }
        if (result != null) {
            checkSources(courseId, sources);
            if (result.generated() && !result.claims().isEmpty()) {
                var claim = result.claims().get(0);
                for (Source source : sources) {
                    if (source.chunkId().equals(claim.chunkId()) && !claim.quote().isBlank()
                            && source.text().contains(claim.quote())) {
                        String text = claim.text();
                        if (item.explanation() != null && !item.explanation().isBlank()) text += "\n题库解析：" + item.explanation();
                        return new Analysis("generated", item.prompt(), selected, correct, text, suggestion, source, claim.quote());
                    }
                }
            }
            if (!"insufficient_evidence".equals(result.reason())) {
                Source first = sources.get(0);
                return new Analysis("extractive", item.prompt(), selected, correct, explanation, suggestion, first, first.text());
            }
        }
        return new Analysis("no_evidence", item.prompt(), selected, correct, explanation, suggestion, null, null);
    }

    private void checkSources(long courseId, List<Source> sources) {
        if (!materials.allCurrent(courseId, sources)) throw new RagException(409, "课程资料已更新，请重新分析");
    }

    private List<Source> retrieve(long courseId, String prompt, String correct) {
        String query = prompt;
        if (!List.of("正确", "错误", "对", "错", "是", "否").contains(correct)) query += " " + correct;
        // The practice bank permits longer questions than BM25. Keep the teacher's explanation
        // available even when an unusually long question exceeds the retrieval budget.
        if (query.length() > Bm25Engine.MAX_QUERY_CHARS
                || engine.tokenize(query).stream().distinct().count() > Bm25Engine.MAX_QUERY_TERMS) return List.of();
        List<Source> sources = materials.activeSources(courseId).stream()
                .filter(s -> s.courseId() == courseId).toList();
        Map<String, Source> byId = new HashMap<>();
        for (Source source : sources) byId.put(source.chunkId(), source);
        var documents = vocabulary.forSources(sources).documents(sources, query);
        return engine.search(documents, query, 3).stream().map(hit -> byId.get(hit.id())).toList();
    }

    private static String suggestion(Item item) {
        if (item.prompt().matches("(?s).*(不正确|不属于|不符合|错误的是|不能).*")) {
            return "先圈出题干中的否定词，再分别判断两个选项是否成立，最后按题目要求反选。";
        }
        if (item.options().size() == 2) return "把题干拆成前提和结论，试着找一个反例，再重新判断。";
        return "先遮住选项写出自己的答案，再逐项标出与题干条件冲突的词，隔天重做。";
    }
}
