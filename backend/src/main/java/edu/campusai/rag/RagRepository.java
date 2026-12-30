package edu.campusai.rag;

import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.RagTypes.Source;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Repository
public class RagRepository {
    private static final String LIVE = "m.published = TRUE AND m.parse_status = 'READY' AND c.version = m.version";
    private static final String SOURCE_SELECT = """
            SELECT c.id AS chunk_id, m.id AS material_id, m.course_id, c.version,
                   m.filename, c.text, c.page_number, c.paragraph_start, c.paragraph_end, c.heading,
                   l.slide_number, l.sheet_name, l.cell_range
            FROM rag_chunk c JOIN rag_material m ON c.material_id = m.id
            LEFT JOIN rag_chunk_location l ON l.chunk_id = c.id
            """;
    private static final String MATERIAL_SELECT = """
            SELECT m.id, m.course_id, m.filename, m.parse_status, m.published, m.version,
                   (SELECT COUNT(*) FROM rag_chunk c WHERE c.material_id=m.id AND c.version=m.version) AS chunk_count,
                   m.error_message,
                   (SELECT mc.chapter_id FROM rag_material_chapter mc WHERE mc.material_id=m.id) AS chapter_id
            FROM rag_material m
            """;
    private final JdbcClient jdbc;

    public RagRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    public List<Material> list(long courseId, boolean management) {
        return list(courseId, management, null);
    }

    public List<Material> list(long courseId, boolean management, Long chapterId) {
        return jdbc.sql(MATERIAL_SELECT + " WHERE m.course_id = :course" +
                        (management ? "" : " AND m.published=TRUE AND m.parse_status='READY'") +
                        " AND (:chapter IS NULL OR EXISTS (SELECT 1 FROM rag_material_chapter mc WHERE mc.material_id=m.id AND mc.chapter_id=:chapter))" +
                        " ORDER BY m.created_at,m.id")
                .param("course", courseId).param("chapter", chapterId, java.sql.Types.BIGINT).query(Material.class).list();
    }

    public Material material(long courseId, String id) {
        return jdbc.sql(MATERIAL_SELECT + " WHERE m.id=:id AND m.course_id=:course")
                .param("id", id).param("course", courseId).query(Material.class).optional()
                .orElseThrow(() -> new RagException(404, "资料不存在或无访问权限"));
    }

    public MaterialState materialState(long courseId, String id, boolean lock) {
        return jdbc.sql("""
                SELECT filename,sha256,parse_status,published,version,parser_version
                FROM rag_material WHERE id=:id AND course_id=:course
                """ + (lock ? " FOR UPDATE" : ""))
                .param("id", id).param("course", courseId).query(MaterialState.class).optional()
                .orElseThrow(() -> new RagException(404, "资料不存在或无访问权限"));
    }

    public FileInfo fileInfo(long courseId, String id) {
        return jdbc.sql("""
                SELECT filename,parse_status,published,version,OCTET_LENGTH(content) AS size_bytes
                FROM rag_material WHERE id=:id AND course_id=:course
                """)
                .param("id", id).param("course", courseId).query(FileInfo.class).optional()
                .orElseThrow(() -> new RagException(404, "资料不存在或无访问权限"));
    }

    public FileStart fileStart(long courseId, String id, Integer version, boolean student, int length) {
        return jdbc.sql("""
                SELECT filename,parse_status,published,version,OCTET_LENGTH(content) AS size_bytes,
                  CASE WHEN (:version IS NULL OR version=:version)
                    AND (:student=FALSE OR (published=TRUE AND parse_status='READY'))
                    THEN SUBSTRING(content,1,:length) END AS first_part
                FROM rag_material WHERE id=:id AND course_id=:course
                """)
                .param("id", id).param("course", courseId).param("version", version, Types.INTEGER)
                .param("student", student).param("length", length).query(FileStart.class).optional()
                .orElseThrow(() -> new RagException(404, "资料不存在或无访问权限"));
    }

    public Optional<byte[]> filePart(long courseId, String id, int version, boolean student, int offset, int length) {
        return jdbc.sql("""
                SELECT SUBSTRING(content,:start,:length) FROM rag_material
                WHERE id=:id AND course_id=:course AND version=:version
                  AND (:student=FALSE OR (published=TRUE AND parse_status='READY'))
                """)
                .param("id", id).param("course", courseId).param("version", version).param("student", student)
                .param("start", offset + 1).param("length", length).query(byte[].class).optional();
    }

    public void create(String id, long courseId, String filename, byte[] content, String sha,
                       int version, String parserVersion, String status, String errorMessage) {
        jdbc.sql("""
                INSERT INTO rag_material(id,course_id,filename,content,sha256,parse_status,published,version,
                                         parser_version,error_message)
                VALUES(:id,:course,:filename,:content,:sha,:status,FALSE,:version,:parser,:error)
                """).param("id", id).param("course", courseId).param("filename", filename)
                .param("content", content).param("sha", sha).param("status", status).param("version", version)
                .param("parser", parserVersion).param("error", errorMessage).update();
    }

    public void beginReplacement(String id, String filename, byte[] content, String sha, int version, String parserVersion) {
        jdbc.sql("""
                UPDATE rag_material SET filename=:filename,content=:content,sha256=:sha,
                parse_status='PROCESSING',published=FALSE,version=:version,parser_version=:parser,
                error_message=NULL,updated_at=CURRENT_TIMESTAMP WHERE id=:id
                """).param("id", id).param("filename", filename).param("content", content)
                .param("sha", sha).param("version", version).param("parser", parserVersion).update();
    }

    public void beginReprocessing(String id, String sha, int version, String parserVersion) {
        jdbc.sql("""
                UPDATE rag_material SET sha256=:sha,parse_status='PROCESSING',published=FALSE,version=:version,
                parser_version=:parser,error_message=NULL,updated_at=CURRENT_TIMESTAMP WHERE id=:id
                """).param("id", id).param("sha", sha).param("version", version).param("parser", parserVersion).update();
    }

    public void clearChunks(String id) {
        jdbc.sql("DELETE FROM rag_chunk WHERE material_id=:id").param("id", id).update();
    }

    public void insertChunk(String id, String materialId, int version, int ordinal, DocumentParser.ParsedChunk chunk) {
        jdbc.sql("""
                INSERT INTO rag_chunk(id,material_id,version,ordinal,text,page_number,paragraph_start,paragraph_end,heading)
                VALUES(:id,:material,:version,:ordinal,:text,:page,:start,:end,:heading)
                """).param("id", id).param("material", materialId).param("version", version)
                .param("ordinal", ordinal).param("text", chunk.text()).param("page", chunk.pageNumber())
                .param("start", chunk.paragraphStart()).param("end", chunk.paragraphEnd())
                .param("heading", chunk.heading()).update();
        if (chunk.slideNumber() != null || chunk.sheetName() != null || chunk.cellRange() != null) {
            jdbc.sql("""
                    INSERT INTO rag_chunk_location(chunk_id,slide_number,sheet_name,cell_range)
                    VALUES(:id,:slide,:sheet,:cells)
                    """).param("id", id).param("slide", chunk.slideNumber())
                    .param("sheet", chunk.sheetName()).param("cells", chunk.cellRange()).update();
        }
    }

    public void finish(String id, String status, String error) {
        jdbc.sql("UPDATE rag_material SET parse_status=:status,error_message=:error,updated_at=CURRENT_TIMESTAMP WHERE id=:id")
                .param("id", id).param("status", status).param("error", error).update();
    }

    public void publish(String id, boolean published) {
        jdbc.sql("UPDATE rag_material SET published=:published,updated_at=CURRENT_TIMESTAMP WHERE id=:id")
                .param("id", id).param("published", published).update();
    }

    public int lockVersion(long courseId, String id) {
        return jdbc.sql("SELECT version FROM rag_material WHERE id=:id AND course_id=:course FOR UPDATE")
                .param("id", id).param("course", courseId).query(Integer.class).optional()
                .orElseThrow(() -> new RagException(404, "资料不存在或无访问权限"));
    }

    public void delete(String id) {
        jdbc.sql("DELETE FROM rag_material WHERE id=:id").param("id", id).update();
    }

    public List<Source> activeSources(long courseId) {
        return jdbc.sql(SOURCE_SELECT + " WHERE m.course_id=:course AND " + LIVE + " ORDER BY c.id")
                .param("course", courseId).query(Source.class).list();
    }

    /** Read only the sampled fragments, in document order, even for a course with thousands of slides. */
    List<Source> sampleSources(long courseId, List<Material> files, int limit) {
        if (files.isEmpty()) return List.of();
        int[] quotas = new int[files.size()];
        int total = files.stream().mapToInt(Material::chunkCount).sum();
        for (int count = 0; count < Math.min(limit, total); ) {
            for (int i = 0; i < files.size() && count < limit; i++) {
                if (quotas[i] < files.get(i).chunkCount()) {
                    quotas[i]++;
                    count++;
                }
            }
        }
        var where = new java.util.StringJoiner(" OR ");
        var params = new java.util.HashMap<String, Object>();
        for (int i = 0; i < files.size(); i++) {
            if (quotas[i] == 0) continue;
            Material file = files.get(i);
            var ordinals = new java.util.ArrayList<Integer>();
            for (int j = 0; j < quotas[i]; j++) {
                ordinals.add(1 + (int) ((j + 0.5) * file.chunkCount() / quotas[i]));
            }
            where.add("(m.id=:file" + i + " AND m.version=:v" + i + " AND c.ordinal IN (:n" + i + "))");
            params.put("file" + i, file.id());
            params.put("v" + i, file.version());
            params.put("n" + i, ordinals);
        }
        if (where.length() == 0) return List.of();
        return jdbc.sql(SOURCE_SELECT + " WHERE m.course_id=:course AND " + LIVE
                        + " AND (" + where + ") ORDER BY m.created_at,m.id,c.ordinal")
                .param("course", courseId).params(params).query(Source.class).list();
    }

    public Optional<Source> source(long courseId, String id) {
        return jdbc.sql(SOURCE_SELECT + " WHERE m.course_id=:course AND c.id=:id AND " + LIVE)
                .param("course", courseId).param("id", id).query(Source.class).optional();
    }

    public boolean allCurrent(long courseId, List<Source> sources) {
        if (sources.isEmpty()) return true;
        List<String> ids = sources.stream().map(Source::chunkId).distinct().toList();
        Set<SourceVersion> expected = sources.stream().map(source -> new SourceVersion(source.chunkId(),
                source.materialId(), source.courseId(), source.version())).collect(Collectors.toSet());
        List<SourceVersion> live = jdbc.sql("""
                SELECT c.id, m.id, m.course_id, c.version FROM rag_chunk c JOIN rag_material m ON m.id=c.material_id
                WHERE m.course_id=:course AND c.id IN (:ids) AND
                """ + LIVE).param("course", courseId).param("ids", ids)
                .query((row, index) -> new SourceVersion(row.getString(1), row.getString(2), row.getLong(3), row.getInt(4)))
                .list();
        return new HashSet<>(live).equals(expected);
    }

    private record SourceVersion(String chunkId, String materialId, long courseId, int version) {}

    public record MaterialState(String filename, String sha256, String parseStatus, boolean published,
                                int version, String parserVersion) {}

    public record FileStart(String filename, String parseStatus, boolean published, int version, int sizeBytes,
                            byte[] firstPart) {}

    public record FileInfo(String filename, String parseStatus, boolean published, int version, int sizeBytes) {}
}
