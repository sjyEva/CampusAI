package edu.campusai.practice;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseManagement;
import edu.campusai.course.CourseRepository;
import edu.campusai.rag.RagException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Service
public class CoursePractice {
    public record Content(String type, String prompt, List<String> options, Integer correct, String explanation) {}
    public record Question(String id, Long chapterId, String chapterTitle, Content content) {}
    public record Form(Long chapterId, String type, String prompt, List<String> options, JsonNode correct, String explanation) {}
    public record Submission(String practiceId, Map<String, JsonNode> answers) {}
    public record Chapter(Long id, String title) {}
    public record PublicQuestion(String id, String type, String prompt, List<String> options) {}
    public record Practice(String id, String courseId, Chapter chapter, List<PublicQuestion> questions) {}
    public record Item(String id, String prompt, List<String> options, List<String> chapterTitles,
                       int selected, int correct, boolean isCorrect, String explanation) {}
    public record Result(String id, String courseId, String courseName, Long chapterId, String chapterTitle,
                         long createdAt, String studentUsername, int correct, int total, int score, List<Item> items) {}
    public record Wrong(String key, Item item, Result attempt) {}

    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final CourseRepository courses;
    private final CourseManagement management;
    private static final String BANK = """
            SELECT q.id,q.chapter_id,ch.title,q.content FROM campus_question q
            LEFT JOIN campus_course_chapter ch ON ch.id=q.chapter_id WHERE q.course_id=?
            """;
    private static final String RECORDS = """
            SELECT p.*,c.name FROM campus_practice p JOIN campus_course c ON c.id=p.course_id
            WHERE p.submitted_at IS NOT NULL
            """;

    public CoursePractice(JdbcTemplate db, ObjectMapper mapper, CourseRepository courses, CourseManagement management) {
        this.db = db;
        this.mapper = mapper;
        this.courses = courses;
        this.management = management;
    }

    private Content decode(String json) {
        try {
            return mapper.readValue(json, Content.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("题目内容无法读取", e);
        }
    }

    private String encode(Content content) {
        try {
            return mapper.writeValueAsString(content);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("题目内容无法保存", e);
        }
    }

    private Chapter chapter(long course, Long id) {
        if (id == null) return new Chapter(null, "全部章节");
        return db.query("SELECT title FROM campus_course_chapter WHERE course_id=? AND id=?",
                (rs, n) -> new Chapter(id, rs.getString(1)), course, id).stream().findFirst()
                .orElseThrow(() -> new RagException(404, "本课程没有这个章节"));
    }

    private void student(Account actor) {
        if (!actor.role().equals("student")) throw new RagException(403, "需要学生身份");
    }

    private void enrolled(Account actor, long course) {
        student(actor);
        courses.findVisibleById(actor, course).orElseThrow(() -> new RagException(404, "课程不可见"));
    }

    private List<Question> questions(long course, Long chapterId) {
        String sql = BANK + (chapterId == null ? "" : " AND q.chapter_id=?") + " ORDER BY q.id";
        Object[] params = chapterId == null ? new Object[]{course} : new Object[]{course, chapterId};
        return db.query(sql, (rs,n) -> new Question(rs.getString(1), rs.getObject(2, Long.class),
                rs.getString(3), decode(rs.getString(4))), params);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Question> bank(Account actor, long course) {
        management.managed(actor, course);
        return questions(course, null);
    }

    private static boolean index(JsonNode value, int size) {
        return value != null && value.isIntegralNumber() && value.canConvertToInt()
                && value.intValue() >= 0 && value.intValue() < size;
    }

    @Transactional
    public Question save(Account actor, long course, String id, Form form) {
        management.managedForUpdate(actor, course);
        Chapter scope = chapter(course, form.chapterId());
        if (!"single".equals(form.type()) && !"boolean".equals(form.type()))
            throw new RagException(400, "请选择单选题或判断题");
        if (form.prompt() == null || form.prompt().isBlank() || form.prompt().length() > 2000)
            throw new RagException(400, "请填写 2000 字以内的题干");
        var options = form.options();
        if (options == null || options.size() < 2 || options.size() > 10 ||
                options.stream().anyMatch(o -> o == null || o.isBlank() || o.length() > 500))
            throw new RagException(400, "请填写 2 至 10 个有效选项，每项最多 500 字");
        options = options.stream().map(String::strip).toList();
        if (new HashSet<>(options).size() != options.size() || ("boolean".equals(form.type()) && options.size() != 2))
            throw new RagException(400, "选项须互异，判断题须有两个选项");
        if (!index(form.correct(), options.size())) throw new RagException(400, "正确选项下标无效");
        String explanation = Objects.requireNonNullElse(form.explanation(), "").strip();
        if (explanation.length() > 2000) throw new RagException(400, "解析最多 2000 字");
        var content = new Content(form.type(), form.prompt().strip(), options, form.correct().intValue(), explanation);
        if (id == null) {
            id = UUID.randomUUID().toString();
            db.update("INSERT INTO campus_question(id,course_id,chapter_id,content) VALUES(?,?,?,?)",
                    id, course, scope.id(), encode(content));
        } else if (db.update("UPDATE campus_question SET chapter_id=?,content=? WHERE course_id=? AND id=?",
                scope.id(), encode(content), course, id) == 0) {
            throw new RagException(404, "本课程没有这道题");
        }
        return new Question(id, scope.id(), scope.id() == null ? null : scope.title(), content);
    }

    @Transactional
    public void remove(Account actor, long course, String id) {
        management.managedForUpdate(actor, course);
        if (db.update("DELETE FROM campus_question WHERE course_id=? AND id=?", course, id) == 0)
            throw new RagException(404, "本课程没有这道题");
    }

    @Transactional
    public Practice start(Account actor, long course, Long chapterId) {
        student(actor);
        courses.findVisibleByIdForUpdate(actor, course)
                .orElseThrow(() -> new RagException(404, "课程不可见"));
        var scope = chapter(course, chapterId);
        var bank = questions(course, chapterId);
        if (bank.isEmpty()) return new Practice(null, Long.toString(course), scope, List.of());
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO campus_practice(id,course_id,student_username,chapter_id,chapter_title,question_count)
                VALUES(?,?,?,?,?,?)
                """, id, course, actor.userName(), chapterId, scope.title(), bank.size());
        var published = new ArrayList<PublicQuestion>();
        for (var question : bank) {
            Content content = question.content();
            db.update("""
                    INSERT INTO campus_practice_item(practice_id,question_id,chapter_title,content,correct_index)
                    VALUES(?,?,?,?,?)
                    """, id, question.id(), question.chapterTitle(), encode(content), content.correct());
            published.add(new PublicQuestion(question.id(), content.type(), content.prompt(), content.options()));
        }
        return new Practice(id, Long.toString(course), scope, published);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result submit(Account actor, long course, Submission form) {
        enrolled(actor, course);
        String id = form.practiceId();
        boolean submitted = db.query("""
                SELECT submitted_at FROM campus_practice WHERE course_id=? AND student_username=? AND id=? FOR UPDATE
                """, (rs,n) -> rs.getObject(1) != null, course, actor.userName(), id).stream().findFirst()
                .orElseThrow(() -> new RagException(404, "练习不存在"));
        if (!submitted) {
            var issued = db.query("SELECT question_id,content FROM campus_practice_item WHERE practice_id=?",
                    (rs,n) -> Map.entry(rs.getString(1), decode(rs.getString(2))), id);
            var answers = form.answers();
            if (answers == null || answers.size() != issued.size()) throw new RagException(400, "请完成本次全部题目");
            int correct = 0;
            for (var q : issued) {
                var answer = answers.get(q.getKey());
                if (!index(answer, q.getValue().options().size())) throw new RagException(400, "缺少答案或选项无效");
                int selected = answer.intValue();
                db.update("UPDATE campus_practice_item SET selected_index=? WHERE practice_id=? AND question_id=?",
                        selected, id, q.getKey());
                if (selected == q.getValue().correct()) correct++;
            }
            db.update("UPDATE campus_practice SET submitted_at=?,correct_count=? WHERE id=?",
                    System.currentTimeMillis(), correct, id);
        }
        return db.queryForObject(RECORDS + " AND p.id=?", this::result, id);
    }

    private Result result(ResultSet rs, int row) throws SQLException {
        String id = rs.getString("id");
        int correct = rs.getInt("correct_count");
        int total = rs.getInt("question_count");
        var items = db.query("""
                SELECT question_id,chapter_title,content,selected_index FROM campus_practice_item
                WHERE practice_id=? ORDER BY question_id
                """, (r,n) -> {
            var content = decode(r.getString(3));
            String title = r.getString(2);
            int selected = r.getInt(4);
            return new Item(r.getString(1), content.prompt(), content.options(), title == null ? List.of() : List.of(title),
                    selected, content.correct(), selected == content.correct(), content.explanation());
        }, id);
        return new Result(id, rs.getString("course_id"), rs.getString("name"), rs.getObject("chapter_id", Long.class),
                rs.getString("chapter_title"), rs.getLong("submitted_at"), rs.getString("student_username"),
                correct, total, (int)Math.round(100.0 * correct / total), items);
    }

    private static final String NEWEST = " ORDER BY p.submitted_at DESC,p.id DESC";

    @Transactional(readOnly = true)
    public List<Result> history(Account actor, Long course) {
        student(actor);
        String sql = RECORDS + """
                 AND p.student_username=? AND EXISTS (SELECT 1 FROM campus_course_enrollment e
                     WHERE e.course_id=p.course_id AND e.student_username=p.student_username)
                """;
        if (course == null) return db.query(sql + NEWEST, this::result, actor.userName());
        enrolled(actor, course);
        return db.query(sql + " AND p.course_id=?" + NEWEST, this::result, actor.userName(), course);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Result> courseResults(Account actor, long course) {
        if (!actor.role().equals("teacher") && !actor.role().equals("admin"))
            throw new RagException(403, "需要课程管理权限");
        courses.findVisibleById(actor, course).orElseThrow(() -> new RagException(404, "课程不存在或无管理权限"));
        return db.query(RECORDS + " AND p.course_id=?" + NEWEST, this::result, course);
    }

    @Transactional(readOnly = true)
    public List<Wrong> wrong(Account actor, Long course) {
        var seen = new HashSet<String>();
        var wrong = new ArrayList<Wrong>();
        for (var attempt : history(actor, course)) {
            for (var item : attempt.items()) {
                String key = attempt.courseId() + ":" + item.id();
                if (seen.add(key) && !item.isCorrect()) wrong.add(new Wrong(key, item, attempt));
            }
        }
        return wrong;
    }
}
