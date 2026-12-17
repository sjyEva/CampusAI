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
    private static final String SUMMARY_COLUMNS =
            "q.question_id, q.question, q.created_at, q.original_status, q.feedback, q.student_user_id";
    private static final String ACCOUNT_COLUMNS = ", a.username AS student_no, a.nickname AS student_name";
    private static final String FROM_RECORDS = " FROM campus_qa_record q";
    private static final String ACCOUNT_JOIN = " LEFT JOIN campus_account a ON a.user_id = q.student_user_id";
    private static final String SELECT_RECORD = "SELECT " + SUMMARY_COLUMNS + ", q.result_json" + FROM_RECORDS;
    private static final String FILTER = """
             WHERE q.course_id = :course AND (:student IS NULL OR q.student_user_id = :student)
               AND (:status IS NULL OR q.original_status = :status)
               AND (:feedback IS NULL OR q.feedback = :feedback OR (:feedback = 'unrated' AND q.feedback IS NULL))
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
        boolean management = studentId == null;
        String sql = "SELECT " + SUMMARY_COLUMNS + (management ? ACCOUNT_COLUMNS : "") + ", q.result_json"
                + FROM_RECORDS + (management ? ACCOUNT_JOIN : "")
                + " WHERE q.course_id=:course AND q.question_id=:id AND (:student IS NULL OR q.student_user_id=:student)";
        return jdbc.sql(sql)
                .param("course", courseId).param("id", questionId).param("student", studentId, Types.BIGINT)
                .query((row, index) -> new Record(summary(row, management), row.getString("result_json"))).optional();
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
        String countSql = "SELECT COUNT(*)" + FROM_RECORDS + FILTER;
        long total = filter(jdbc.sql(countSql), courseId, studentId, status, feedback).query(Long.class).single();
        long offset = (long) (page - 1) * pageSize;
        if (offset >= total) return new Page(List.of(), page, pageSize, total);
        String listSql = "SELECT " + SUMMARY_COLUMNS + (management ? ACCOUNT_COLUMNS : "")
                + FROM_RECORDS + (management ? ACCOUNT_JOIN : "") + FILTER
                + " ORDER BY q.created_at DESC, q.question_id DESC LIMIT :limit OFFSET :offset";
        List<Summary> items = filter(jdbc.sql(listSql), courseId, studentId, status, feedback)
                .param("limit", pageSize).param("offset", offset)
                .query((row, index) -> summary(row, management)).list();
        return new Page(items, page, pageSize, total);
    }

    Optional<Summary> feedback(long courseId, long studentId, String id, String feedback) {
        String scope = " WHERE course_id=:course AND student_user_id=:student AND question_id=:id";
        jdbc.sql("UPDATE campus_qa_record SET feedback=:feedback" + scope)
                .param("course", courseId).param("student", studentId).param("id", id).param("feedback", feedback).update();
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + FROM_RECORDS + scope)
                .param("course", courseId).param("student", studentId).param("id", id)
                .query((row, index) -> summary(row, false)).optional();
    }

    private static JdbcClient.StatementSpec filter(JdbcClient.StatementSpec query, long courseId,
                                                  Long studentId, String status, String feedback) {
        return query.param("course", courseId).param("student", studentId, Types.BIGINT)
                .param("status", status, Types.VARCHAR).param("feedback", feedback, Types.VARCHAR);
    }

    private static Summary summary(ResultSet row, boolean management) throws SQLException {
        Long studentUserId = null;
        String studentName = null;
        String studentNo = null;
        if (management) {
            long id = row.getLong("student_user_id");
            studentUserId = row.wasNull() ? null : id;
            studentNo = blankToNull(row.getString("student_no"));
            studentName = blankToNull(row.getString("student_name"));
        }
        return new Summary(row.getString("question_id"), row.getString("question"), row.getTimestamp("created_at").toInstant(),
                row.getString("original_status"), row.getString("feedback"), studentUserId, studentName, studentNo);
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    record Record(Summary summary, String resultJson) {}
}
