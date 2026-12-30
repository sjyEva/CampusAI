package edu.campusai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.TeachingTopics.Question;
import edu.campusai.rag.TeachingTopics.Topic;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
final class TeachingWeekly {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_RECORDS = 500;
    private static final int MAX_CHUNKS = 256;
    private static final String ENROLLED = """
            SELECT a.user_id FROM campus_account a
            JOIN campus_course_enrollment e ON e.student_username=a.username
            LEFT JOIN campus_account_access r ON r.user_id=a.user_id
            WHERE e.course_id=:course AND COALESCE(r.enabled,TRUE)
              AND COALESCE(r.account_role,'student')='student'
            """;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final RagRepository materials;

    TeachingWeekly(JdbcClient db, ObjectMapper json, RagRepository materials) {
        this.db = db;
        this.json = json;
        this.materials = materials;
    }

    record Report(int minPeople, boolean recentOnly, boolean sampledMaterials, List<Topic> topics) {}

    Report generate(long course) {
        Instant end = Instant.now();
        Instant start = end.atZone(ZONE).toLocalDate().minusDays(6).atStartOfDay(ZONE).toInstant();
        var files = materials.list(course, false);
        var versions = files.stream().collect(Collectors.toMap(Material::id, Material::version));
        var rows = db.sql("""
                SELECT q.student_user_id, q.question, q.original_status, q.feedback, q.result_json
                FROM campus_qa_record q
                WHERE q.course_id=:course AND q.created_at>=:start AND q.created_at<:end
                  AND q.original_status IN ('generated','retrieval_only','no_evidence','sources_changed')
                  AND q.student_user_id IN (
                """ + ENROLLED + ") ORDER BY q.created_at DESC, q.question_id DESC LIMIT :limit")
                .param("course", course).param("start", Timestamp.from(start)).param("end", Timestamp.from(end))
                .param("limit", MAX_RECORDS + 1).query((rs, n) -> {
            String status = rs.getString(3);
            boolean changed = "sources_changed".equals(status) || changed(rs.getString(5), versions);
            return new Question(rs.getLong(1), rs.getString(2), "no_evidence".equals(status), changed,
                    "unhelpful".equals(rs.getString(4)));
        }).list();
        boolean recentOnly = rows.size() > MAX_RECORDS;
        if (recentOnly) rows = rows.subList(0, MAX_RECORDS);
        var participants = rows.stream().map(Question::person).distinct().toList();
        if (participants.size() < TeachingTopics.MIN_PEOPLE) {
            return new Report(TeachingTopics.MIN_PEOPLE, false, false, List.of());
        }
        var sources = materials.sampleSources(course, files, MAX_CHUNKS);
        var topics = TeachingTopics.group(rows, sources);
        if (!files.equals(materials.list(course, false)) || !materials.allCurrent(course, sources)) {
            throw new RagException(409, "资料已更新，请刷新选题");
        }
        // A withdrawal or role change can invalidate even a single topic's three-person threshold.
        int stillEnrolled = db.sql(ENROLLED + " AND a.user_id IN (:participants)")
                .param("course", course).param("participants", participants).query(Long.class).list().size();
        if (stillEnrolled != participants.size()) throw new RagException(409, "选课信息已更新，请刷新选题");
        boolean sampled = files.stream().mapToLong(Material::chunkCount).sum() > MAX_CHUNKS;
        return new Report(TeachingTopics.MIN_PEOPLE, recentOnly, sampled, topics);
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
}
