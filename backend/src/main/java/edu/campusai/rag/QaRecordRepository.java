package edu.campusai.rag;

import edu.campusai.rag.QaTypes.Page;
import edu.campusai.rag.QaTypes.Summary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;

@Repository
class QaRecordRepository {
    private static final String SUMMARY_COLUMNS = "question_id, question, created_at, original_status, feedback, student_user_id";
    private static final String SELECT_RECORD = "SELECT " + SUMMARY_COLUMNS + ", result_json FROM campus_qa_record";
    private static final String FILTER = """
             WHERE course_id = :course AND (:student IS NULL OR student_user_id = :student)
               AND (:status IS NULL OR original_status = :status)
               AND (:feedback IS NULL OR feedback = :feedback OR (:feedback = 'unrated' AND feedback IS NULL))
            """;
    private final JdbcClient jdbc;

    QaRecordRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Record> byRequest(long courseId, long studentId, String requestId) {
        return jdbc.sql(SELECT_RECORD + " WHERE course_id=:course AND student_user_id=:student AND request_id=:request")
                .param("course", courseId).param("student", studentId).param("request", requestId)
                .query((row, index) -> new Record(summary(row, false), row.getString("result_json"))).optional();
    }

    Optional<Record> detail(long courseId, Long studentId, String questionId) {
        return jdbc.sql(SELECT_RECORD + " WHERE course_id=:course AND question_id=:id"
                        + " AND (:student IS NULL OR student_user_id=:student)")
                .param("course", courseId).param("id", questionId).param("student", studentId, Types.BIGINT)
                .query((row, index) -> new Record(summary(row, studentId == null), row.getString("result_json"))).optional();
    }

    void insert(long courseId, long studentId, String requestId, String questionId, String question,
                String originalStatus, String resultJson) {
        jdbc.sql("""
                INSERT INTO campus_qa_record (question_id, course_id, student_user_id, request_id, question, original_status, result_json)
                VALUES (:id, :course, :student, :request, :question, :status, :result)
                """).param("id", questionId).param("course", courseId).param("student", studentId)
                .param("request", requestId, Types.VARCHAR).param("question", question).param("status", originalStatus)
                .param("result", resultJson).update();
    }

    Page page(long courseId, Long studentId, String status, String feedback, int page, int pageSize, boolean management) {
        long total = filter(jdbc.sql("SELECT COUNT(*) FROM campus_qa_record" + FILTER), courseId, studentId, status, feedback)
                .query(Long.class).single();
        long offset = (long) (page - 1) * pageSize;
        List<Summary> items = offset >= total ? List.of() : filter(jdbc.sql("SELECT " + SUMMARY_COLUMNS
                        + " FROM campus_qa_record" + FILTER + " ORDER BY created_at DESC, question_id DESC LIMIT :limit OFFSET :offset"),
                courseId, studentId, status, feedback).param("limit", pageSize).param("offset", offset)
                .query((row, index) -> summary(row, management)).list();
        return new Page(items, page, pageSize, total);
    }

    Optional<Summary> feedback(long courseId, long studentId, String id, String feedback) {
        String scope = " WHERE course_id=:course AND student_user_id=:student AND question_id=:id";
        jdbc.sql("UPDATE campus_qa_record SET feedback=:feedback" + scope)
                .param("course", courseId).param("student", studentId).param("id", id).param("feedback", feedback).update();
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + " FROM campus_qa_record" + scope)
                .param("course", courseId).param("student", studentId).param("id", id)
                .query((row, index) -> summary(row, false)).optional();
    }

    private static JdbcClient.StatementSpec filter(JdbcClient.StatementSpec query, long courseId,
                                                  Long studentId, String status, String feedback) {
        return query.param("course", courseId).param("student", studentId, Types.BIGINT)
                .param("status", status, Types.VARCHAR).param("feedback", feedback, Types.VARCHAR);
    }

    private static Summary summary(ResultSet row, boolean management) throws SQLException {
        return new Summary(row.getString("question_id"), row.getString("question"), row.getTimestamp("created_at").toInstant(),
                row.getString("original_status"), row.getString("feedback"), management ? row.getLong("student_user_id") : null);
    }

    record Record(Summary summary, String resultJson) {}
}
