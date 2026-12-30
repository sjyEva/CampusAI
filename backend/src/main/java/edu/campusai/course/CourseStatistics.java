package edu.campusai.course;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.RagException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoField;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class CourseStatistics {
    private static final Pattern SPACE = Pattern.compile("(?U)\\s+");
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final CourseRepository courses;

    public CourseStatistics(JdbcTemplate db, CourseRepository courses) {
        this.db = db;
        this.courses = courses;
    }

    public record Popular(String question, long count) {}
    public record Practice(long submissionCount, long answeredCount, long correctCount, Double accuracyPercent) {}
    public record Statistics(long visitCount, List<Popular> hotQuestions, Practice practice) {}

    public CourseRepository.CourseSummary enter(Account actor, long course, String eventId) {
        if (!"student".equals(actor.role())) throw new RagException(403, "需要学生身份");
        if (!eventId.matches("[A-Za-z0-9_-]{1,64}")) throw new RagException(400, "访问事件编号无效");
        var visible = courses.findVisibleById(actor, course).orElseThrow(() -> new RagException(404, "课程不可见"));
        try {
            db.update("INSERT INTO campus_course_visit(course_id,student_username,event_id,entered_at) VALUES(?,?,?,?)",
                    course, actor.userName(), eventId, System.currentTimeMillis());
        } catch (DuplicateKeyException e) {
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM campus_course_visit WHERE event_id=? AND course_id=? AND student_username=?
                    """, Long.class, eventId, course, actor.userName()) == 0)
                throw new RagException(409, "访问事件编号已被使用");
        } catch (DataIntegrityViolationException conflict) {
            if (courses.findVisibleById(actor, course).isEmpty()) throw new RagException(404, "课程不可见");
            throw conflict;
        }
        return visible;
    }

    private static Instant boundary(String value) {
        try {
            var parsed = DateTimeFormatter.ISO_DATE_TIME.parse(value);
            var time = parsed.isSupported(ChronoField.INSTANT_SECONDS) ? Instant.from(parsed)
                    : LocalDateTime.from(parsed).atZone(BEIJING).toInstant();
            if (time.getNano() % 1_000_000 != 0 || time.atZone(BEIJING).getYear() < 1000
                    || time.atZone(BEIJING).getYear() > 9999) throw new RagException(400, "时间范围或精度无效");
            return time;
        } catch (DateTimeException e) {
            throw new RagException(400, "时间请使用 ISO 日期时间，例如 2026-12-07T00:00:00");
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Statistics query(Account actor, long course, String from, String until) {
        if (!actor.role().equals("teacher") && !actor.role().equals("admin"))
            throw new RagException(403, "需要课程管理权限");
        if (courses.findVisibleById(actor, course).isEmpty()) throw new RagException(404, "课程不可见");
        var start = boundary(from);
        var end = boundary(until);
        if (end.isBefore(start)) throw new RagException(400, "结束时间不能早于开始时间");
        long visits = db.queryForObject("""
                SELECT COUNT(*) FROM campus_course_visit v JOIN campus_course_enrollment e
                ON e.course_id=v.course_id AND e.student_username=v.student_username
                WHERE v.course_id=? AND v.entered_at>=? AND v.entered_at<?
                """, Long.class, course, start.toEpochMilli(), end.toEpochMilli());
        var practice = db.queryForObject("""
                SELECT COUNT(*), COALESCE(SUM(p.question_count),0), COALESCE(SUM(p.correct_count),0)
                FROM campus_practice p JOIN campus_course_enrollment e
                ON e.course_id=p.course_id AND e.student_username=p.student_username
                WHERE p.course_id=? AND p.submitted_at>=? AND p.submitted_at<? AND p.question_count>0
                """, (r,n) -> {
            long total = r.getLong(2);
            long correct = r.getLong(3);
            return new Practice(r.getLong(1), total, correct, total == 0 ? null : 100.0 * correct / total);
        }, course, start.toEpochMilli(), end.toEpochMilli());
        Map<String, Long> counts = new HashMap<>();
        db.query("""
                SELECT q.question FROM campus_qa_record q JOIN campus_account a ON a.user_id=q.student_user_id
                JOIN campus_course_enrollment e ON e.course_id=q.course_id AND e.student_username=a.username
                WHERE q.course_id=? AND q.created_at>=? AND q.created_at<?
                AND q.original_status IN ('generated','retrieval_only','no_evidence','sources_changed')
                """, r -> {
            String question = SPACE.matcher(r.getString(1)).replaceAll(" ").strip();
            counts.merge(question, 1L, Long::sum);
        }, course, Timestamp.from(start), Timestamp.from(end));
        var hot = counts.entrySet().stream().map(e -> new Popular(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(Popular::count).reversed().thenComparing(Popular::question)).toList();
        return new Statistics(visits, hot, practice);
    }
}
