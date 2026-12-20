package edu.campusai.course;

import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.RagException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CourseManagement {
    private final JdbcClient jdbc;
    private final Accounts accounts;
    private final SecureRandom random = new SecureRandom();

    public CourseManagement(JdbcClient jdbc, Accounts accounts) {
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    public record CourseForm(String courseCode, String name, String description, String teacherUsername) {}
    public record ChapterForm(String title, Integer sortOrder) {}
    public record ManagedCourse(long id, String courseCode, String name, String description, String teacherUsername,
                                String joinCode) {}
    public record Invitation(String joinCode) {}
    public record Enrollment(CourseRepository.CourseSummary course, boolean alreadyJoined) {}

    private static final String SELECT_COURSE = """
            SELECT c.id, c.course_code, c.name, c.description, c.teacher_username,
                   (SELECT i.join_code FROM campus_course_invitation i WHERE i.course_id=c.id) AS join_code
            FROM campus_course c WHERE c.id = ?
            """;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ManagedCourse create(Account actor, CourseForm form) {
        requireRole(actor, "admin");
        long id = newId();
        String teacher = teacher(form.teacherUsername());
        try {
            jdbc.sql("INSERT INTO campus_course (id, course_code, name, description, teacher_username) VALUES (?,?,?,?,?)")
                    .params(id, text(form.courseCode(), 20), text(form.name(), 120),
                            description(form.description()), teacher).update();
        } catch (DuplicateKeyException ex) {
            throw new RagException(409, "课程编号已存在，请刷新后重试");
        }
        return managed(actor, id);
    }

    @Transactional(readOnly = true)
    public ManagedCourse managed(Account actor, long id) {
        return findManagedCourse(actor, id, SELECT_COURSE);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ManagedCourse managedForUpdate(Account actor, long id) {
        return findManagedCourse(actor, id, SELECT_COURSE + " FOR UPDATE");
    }

    private ManagedCourse findManagedCourse(Account actor, long id, String sql) {
        if (!actor.role().equals("teacher") && !actor.role().equals("admin"))
            throw new RagException(403, "需要课程管理权限");
        return jdbc.sql(sql).param(id).query(ManagedCourse.class).optional()
                .filter(course -> actor.role().equals("admin") || course.teacherUsername().equals(actor.userName()))
                .orElseThrow(() -> new RagException(404, "课程不存在或无管理权限"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ManagedCourse edit(Account actor, long id, CourseForm form) {
        var current = managedForUpdate(actor, id);
        String owner = current.teacherUsername();
        if (form.teacherUsername() != null && !owner.equals(form.teacherUsername())) {
            requireRole(actor, "admin");
            owner = teacher(form.teacherUsername());
        }
        try {
            jdbc.sql("UPDATE campus_course SET course_code=?, name=?, description=?, teacher_username=? WHERE id=?")
                    .params(form.courseCode() == null ? current.courseCode() : text(form.courseCode(), 20),
                            form.name() == null ? current.name() : text(form.name(), 120),
                            form.description() == null ? current.description() : description(form.description()),
                            owner, id).update();
        } catch (DuplicateKeyException ex) {
            throw new RagException(409, "课程编号已存在");
        }
        return managed(actor, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Account actor, long id) {
        try {
            managedForUpdate(actor, id);
            // Remove restrictive foreign keys before the course. Existing cascades remove
            // material content dependencies, practice items, invitations, Q&A and visits.
            jdbc.sql("DELETE FROM rag_material WHERE course_id=?").param(id).update();
            jdbc.sql("DELETE FROM campus_question WHERE course_id=?").param(id).update();
            jdbc.sql("DELETE FROM campus_practice WHERE course_id=?").param(id).update();
            jdbc.sql("DELETE FROM campus_course_chapter WHERE course_id=?").param(id).update();
            jdbc.sql("DELETE FROM campus_course_enrollment WHERE course_id=?").param(id).update();
            jdbc.sql("DELETE FROM campus_course WHERE id=?").param(id).update();
        } catch (DataIntegrityViolationException ex) {
            throw new RagException(409, "课程关联数据存在冲突，无法删除");
        } catch (ConcurrencyFailureException ex) {
            throw new RagException(409, "课程正在被其他操作修改，请稍后重试");
        }
    }

    public CourseRepository.ChapterSummary chapter(Account actor, long courseId, Long chapterId, ChapterForm form) {
        managedForUpdate(actor, courseId);
        if (chapterId == null) {
            long id = newId();
            var result = new CourseRepository.ChapterSummary(id, text(form.title(), 120), order(form.sortOrder()));
            jdbc.sql("INSERT INTO campus_course_chapter (id, course_id, title, sort_order) VALUES (?,?,?,?)")
                    .params(id, courseId, result.title(), result.sortOrder()).update();
            return result;
        }
        var current = jdbc.sql("SELECT id, title, sort_order FROM campus_course_chapter WHERE course_id=? AND id=?")
                .params(courseId, chapterId).query(CourseRepository.ChapterSummary.class).optional()
                .orElseThrow(() -> new RagException(404, "本课程没有这个章节"));
        var result = new CourseRepository.ChapterSummary(chapterId,
                form.title() == null ? current.title() : text(form.title(), 120),
                form.sortOrder() == null ? current.sortOrder() : order(form.sortOrder()));
        jdbc.sql("UPDATE campus_course_chapter SET title=?, sort_order=? WHERE course_id=? AND id=?")
                .params(result.title(), result.sortOrder(), courseId, chapterId).update();
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteChapter(Account actor, long courseId, long chapterId) {
        try {
            managedForUpdate(actor, courseId);
            jdbc.sql("SELECT id FROM campus_course_chapter WHERE course_id=? AND id=? FOR UPDATE")
                    .params(courseId, chapterId).query(Long.class).optional()
                    .orElseThrow(() -> new RagException(404, "本课程没有这个章节"));

            // Scope both deletes to the course. A stray cross-course FK must roll back the operation.
            jdbc.sql("""
                    DELETE FROM rag_material WHERE course_id=? AND id IN
                        (SELECT material_id FROM rag_material_chapter WHERE chapter_id=?)
                    """).params(courseId, chapterId).update();
            // Issued practices own their snapshots, including the original chapter title and answers.
            jdbc.sql("DELETE FROM campus_question WHERE course_id=? AND chapter_id=?")
                    .params(courseId, chapterId).update();
            jdbc.sql("DELETE FROM campus_course_chapter WHERE course_id=? AND id=?")
                    .params(courseId, chapterId).update();
        } catch (DataIntegrityViolationException ex) {
            throw new RagException(409, "章节关联数据冲突，删除已撤销，请检查资料和题目的课程归属");
        } catch (ConcurrencyFailureException ex) {
            throw new RagException(409, "章节正在被其他操作修改，请刷新后重试");
        }
    }

    public Invitation rotate(Account actor, long courseId) {
        managedForUpdate(actor, courseId);
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase(Locale.ROOT);
        jdbc.sql("DELETE FROM campus_course_invitation WHERE course_id=?").param(courseId).update();
        jdbc.sql("INSERT INTO campus_course_invitation (course_id, join_code) VALUES (?,?)").params(courseId, code).update();
        return new Invitation(code);
    }

    public Enrollment join(Account actor, Invitation invitation) {
        requireRole(actor, "student");
        String code = text(invitation.joinCode(), 32).toUpperCase(Locale.ROOT);
        long id = jdbc.sql("SELECT course_id FROM campus_course_invitation WHERE join_code=?")
                .param(code).query(Long.class).optional()
                .orElseThrow(() -> new RagException(404, "加入码无效"));
        var course = jdbc.sql("SELECT id, course_code, name, description FROM campus_course WHERE id=? FOR UPDATE")
                .param(id).query(CourseRepository.CourseSummary.class).optional()
                .orElseThrow(() -> new RagException(404, "加入码无效"));
        if (jdbc.sql("SELECT join_code FROM campus_course_invitation WHERE course_id=? FOR UPDATE")
                .param(id).query(String.class).optional().filter(code::equals).isEmpty())
            throw new RagException(404, "加入码无效");
        boolean exists = jdbc.sql("SELECT course_id FROM campus_course_enrollment WHERE course_id=? AND student_username=? FOR UPDATE")
                .params(id, actor.userName()).query(Long.class).optional().isPresent();
        if (!exists) {
            jdbc.sql("INSERT INTO campus_course_enrollment (course_id, student_username) VALUES (?,?)")
                    .params(course.id(), actor.userName()).update();
        }
        return new Enrollment(course, exists);
    }

    static void requireRole(Account actor, String role) {
        if (!actor.role().equals(role)) throw new RagException(403, "当前角色无权执行此操作");
    }

    private String teacher(String username) {
        String value = text(username, 50);
        try {
            Account candidate = accounts.findForCourseAssignment(value);
            if (candidate.role().equals("teacher")) return candidate.userName();
        } catch (UsernameNotFoundException ex) {
            throw new RagException(400, "教师账号不存在");
        }
        throw new RagException(400, "请选择教师账号");
    }

    private static int order(Integer value) {
        if (value == null || value < 0) throw new RagException(400, "sortOrder 必须为非负整数");
        return value;
    }

    private static String text(String input, int limit) {
        if (input == null || input.isBlank() || input.strip().length() > limit)
            throw new RagException(400, "必填字段为空或超过长度限制");
        return input.strip();
    }

    private static String description(String value) {
        if (value == null) return "";
        if (value.length() > 400) throw new RagException(400, "课程说明最多 400 个字符");
        return value.strip();
    }

    private long newId() {
        // 保留样例编号，生成的编号可由 JavaScript 精确表示。
        return random.nextLong(1000, 1L << 52);
    }
}
