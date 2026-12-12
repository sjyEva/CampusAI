package edu.campusai.course;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.RagAccess;
import edu.campusai.rag.RagException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class MaterialStatistics {
    private static final Logger log = LoggerFactory.getLogger(MaterialStatistics.class);
    private final JdbcClient jdbc;
    private final RagAccess access;

    public MaterialStatistics(JdbcClient jdbc, RagAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    public record Summary(long courseId, String materialId, String filename, int version,
                          long favoriteCount, long visitCount) {}

    public List<Summary> list(Account actor, long courseId) {
        access.manage(actor, courseId);
        return jdbc.sql("""
                SELECT m.course_id, m.id AS material_id, m.filename, m.version,
                    (SELECT COUNT(*) FROM campus_material_favorite f
                     JOIN campus_course_enrollment e ON e.student_username=f.student_username
                     WHERE f.material_id=m.id AND e.course_id=m.course_id) AS favorite_count,
                    (SELECT COUNT(*) FROM campus_material_visit v WHERE v.material_id=m.id) AS visit_count
                FROM rag_material m WHERE m.course_id=? ORDER BY m.filename,m.id
                """).param(courseId).query(Summary.class).list();
    }

    public void recordPreviewOpen(Account actor, long courseId, String materialId, int version, String eventId) {
        try {
            record(actor, courseId, materialId, version, "open", eventId);
        } catch (DataAccessResourceFailureException | TransientDataAccessException unavailable) {
            log.debug("Could not record PDF preview visit ({})", unavailable.getClass().getSimpleName());
        }
    }

    public void record(Account actor, long courseId, String materialId, int version, String action, String eventId) {
        if (!actor.role().equals("student")) return;
        String key = eventId == null ? UUID.randomUUID().toString() : eventId;
        if (!key.matches("[A-Za-z0-9_-]{1,64}")) throw new RagException(400, "资料访问事件编号无效");
        try {
            int inserted = jdbc.sql("""
                    INSERT INTO campus_material_visit(material_id,student_username,action_type,event_id,visited_at)
                    SELECT m.id,e.student_username,?,?,? FROM rag_material m
                    JOIN campus_course_enrollment e ON e.course_id=m.course_id
                    WHERE m.id=? AND m.course_id=? AND m.version=? AND m.published=TRUE AND m.parse_status='READY'
                      AND e.student_username=?
                    """).params(action, key, System.currentTimeMillis(), materialId, courseId, version, actor.userName()).update();
            if (inserted == 0) throw new RagException(404, "资料不可访问或版本已变化");
        } catch (DuplicateKeyException repeated) {
            // 同一学生重试同一次打开或下载，保留首次访问时间。
        } catch (DataIntegrityViolationException conflict) {
            access.read(actor, courseId);
            throw conflict;
        }
    }
}
