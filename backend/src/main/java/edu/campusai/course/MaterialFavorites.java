package edu.campusai.course;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.RagAccess;
import edu.campusai.rag.RagException;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MaterialFavorites {
    private final JdbcClient jdbc;
    private final RagAccess access;

    public MaterialFavorites(JdbcClient jdbc, RagAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    public record Favorite(long courseId, String materialId, String filename, int version) {}

    public List<Favorite> list(Account actor) {
        CourseManagement.requireRole(actor, "student");
        return jdbc.sql("""
                SELECT m.course_id, m.id AS material_id, m.filename, m.version FROM campus_material_favorite f
                JOIN rag_material m ON m.id=f.material_id
                JOIN campus_course_enrollment e ON e.course_id=m.course_id AND e.student_username=f.student_username
                WHERE f.student_username=? AND m.published=TRUE AND m.parse_status='READY'
                ORDER BY m.course_id, m.filename, m.id
                """).param(actor.userName()).query(Favorite.class).list();
    }

    @Transactional
    public void change(Account actor, long courseId, String materialId, boolean enabled) {
        CourseManagement.requireRole(actor, "student");
        access.read(actor, courseId);
        if (jdbc.sql("""
                SELECT id FROM rag_material WHERE id=? AND course_id=? AND published=TRUE AND parse_status='READY'
                FOR UPDATE
                """).params(materialId, courseId).query(String.class).optional().isEmpty())
            throw new RagException(404, "资料不存在或不可访问");
        if (enabled) {
            jdbc.sql("""
                    INSERT INTO campus_material_favorite (student_username, material_id)
                    SELECT ?,? WHERE NOT EXISTS
                    (SELECT 1 FROM campus_material_favorite WHERE student_username=? AND material_id=?)
                    """).params(actor.userName(), materialId, actor.userName(), materialId).update();
        } else {
            jdbc.sql("DELETE FROM campus_material_favorite WHERE student_username=? AND material_id=?")
                    .params(actor.userName(), materialId).update();
        }
    }
}
