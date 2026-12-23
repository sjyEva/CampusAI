package edu.campusai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.RagTypes.Source;
import edu.campusai.rag.TeachingTopics.Group;
import edu.campusai.rag.TeachingTopics.Question;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
final class TeachingWeekly {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_RECORDS = 500;
    private static final int MAX_CHUNKS = 256;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final RagRepository materials;
    private final TeachingTopics topics;
    private final TeachingAdvice advice;

    TeachingWeekly(JdbcTemplate db, ObjectMapper json, RagRepository materials, TeachingTopics topics,
                   TeachingAdvice advice) {
        this.db = db;
        this.json = json;
        this.materials = materials;
        this.topics = topics;
        this.advice = advice;
    }

    record Practice(long submissions, long correct, long answered, long accuracy) {}
    record Candidate(String filename, int version, Integer page, Integer slide, Integer paragraph, String sheet) {}
    record Topic(String title, String intent, int count, int people, int missing, int changed, int negative,
                 Candidate candidate, List<String> checks, String activity) {}
    record Report(String fromDate, String untilTime, Long visits, Integer questions, Practice practice,
                  int minPeople, boolean recentOnly, boolean sampledMaterials, boolean assisted,
                  List<Topic> topics, String recommendation) {}

    Report generate(long course, Runnable recheck) {
        Instant end = Instant.now();
        var fromDate = end.atZone(ZONE).toLocalDate().minusDays(6);
        Instant start = fromDate.atStartOfDay(ZONE).toInstant();
        Long visits = db.queryForObject("""
                SELECT CASE WHEN COUNT(DISTINCT v.student_username)>=? THEN COUNT(*) ELSE NULL END
                FROM campus_course_visit v JOIN campus_course_enrollment e
                  ON e.course_id=v.course_id AND e.student_username=v.student_username
                WHERE v.course_id=? AND v.entered_at>=? AND v.entered_at<?
                """, Long.class, TeachingTopics.MIN_PEOPLE, course, start.toEpochMilli(), end.toEpochMilli());
        Practice practice = db.queryForObject("""
                SELECT COUNT(*), SUM(p.correct_count), SUM(p.question_count), COUNT(DISTINCT p.student_username)
                FROM campus_practice p JOIN campus_course_enrollment e
                  ON e.course_id=p.course_id AND e.student_username=p.student_username
                WHERE p.course_id=? AND p.submitted_at>=? AND p.submitted_at<? AND p.question_count>0
                """, (rs, n) -> rs.getLong(4) < TeachingTopics.MIN_PEOPLE ? null
                : new Practice(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                        Math.round(100.0 * rs.getLong(2) / rs.getLong(3))),
                course, start.toEpochMilli(), end.toEpochMilli());

        var files = materials.list(course, false);
        var versions = files.stream().collect(Collectors.toMap(Material::id, Material::version));
        var rows = db.query("""
                SELECT q.student_user_id, q.question, q.original_status, q.feedback, q.result_json
                FROM campus_qa_record q JOIN campus_account a ON a.user_id=q.student_user_id
                JOIN campus_course_enrollment e ON e.course_id=q.course_id AND e.student_username=a.username
                WHERE q.course_id=? AND q.created_at>=? AND q.created_at<?
                ORDER BY q.created_at DESC, q.question_id DESC LIMIT ?
                """, (rs, n) -> {
            String status = rs.getString(3);
            boolean changed = "sources_changed".equals(status) || changed(rs.getString(5), versions);
            return new Question(rs.getLong(1), rs.getString(2), "no_evidence".equals(status), changed,
                    "unhelpful".equals(rs.getString(4)));
        }, course, Timestamp.from(start), Timestamp.from(end), MAX_RECORDS + 1);
        boolean recentOnly = rows.size() > MAX_RECORDS;
        if (recentOnly) rows = rows.subList(0, MAX_RECORDS);
        boolean enough = rows.stream().map(Question::person).distinct().count() >= TeachingTopics.MIN_PEOPLE;
        var sources = enough ? materials.studySources(course, files, MAX_CHUNKS) : List.<Source>of();
        var groups = topics.group(rows, sources);
        var suggestion = advice.choose(groups, recheck);
        recheck.run();
        // The optional provider call can outlive a replacement, publication or withdrawal.
        if (!files.equals(materials.list(course, false)) || !materials.allCurrent(course, sources)) {
            throw new RagException(409, "资料已更新，请重新生成周报");
        }
        var result = new ArrayList<Topic>();
        for (int i = 0; i < groups.size(); i++) {
            var item = groups.get(i);
            Source hit = item.candidate();
            Candidate candidate = hit == null ? null : new Candidate(hit.filename(), hit.version(),
                    hit.pageNumber(), hit.slideNumber(), hit.paragraphStart(), hit.sheetName());
            result.add(new Topic(item.title(), item.intent(), item.count(), item.people(), item.missing(),
                    item.changed(), item.negative(), candidate, checks(item), suggestion.actions().get(i)));
        }
        boolean sampled = enough && files.stream().mapToLong(Material::chunkCount).sum() > MAX_CHUNKS;
        return new Report(fromDate.toString(), end.atZone(ZONE).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                visits, enough ? rows.size() : null, practice, TeachingTopics.MIN_PEOPLE, enough && recentOnly,
                sampled, suggestion.assisted(), result, recommendation(groups, practice));
    }

    private boolean changed(String stored, Map<String, Integer> versions) {
        try {
            JsonNode answer = json.readTree(stored);
            if (answer == null || !answer.isObject()) return true;
            for (var source : answer.path("citations")) if (!live(source, versions)) return true;
            for (var hit : answer.path("evidence")) if (!live(hit.path("source"), versions)) return true;
            return false;
        } catch (JsonProcessingException invalid) {
            return true;
        }
    }

    private static boolean live(JsonNode source, Map<String, Integer> versions) {
        return Objects.equals(versions.get(source.path("materialId").asText()), source.path("version").asInt(-1));
    }

    private static List<String> checks(Group item) {
        List<String> steps = new ArrayList<>();
        if (item.changed() > 0) steps.add("检查引用资料的发布状态和版本，用新版资料重新提问。");
        if (item.missing() > 0) steps.add(item.candidate() == null
                ? "在已发布资料中搜索同义词。确认缺少内容后，补充定义与例子，再试问。"
                : "对照候选位置核实能否回答原问题。已有答案时补齐别名或标题，仍缺内容时补一段示例。");
        if (item.negative() > 0) steps.add("到问答页筛选“没有帮助”，对照引用检查遗漏的条件和解释步骤。");
        return steps;
    }

    private static String recommendation(List<Group> groups, Practice practice) {
        for (var group : groups) {
            if (!checks(group).isEmpty()) return "优先复核「" + group.title() + "」。" + checks(group).get(0);
        }
        if (practice != null && practice.accuracy() < 70)
            return "本周练习正确率低于 70%。从题库选一题常见误选题，课上讲解判断依据，再用变式题复核。";
        if (!groups.isEmpty()) return "下节课先用三分钟回顾「" + groups.get(0).title() + "」，请学生用自己的话说明关键条件。";
        return "当前还没有可展示的共性提问。可在课后收集一分钟疑问，等更多学生参与后再复核。";
    }
}
