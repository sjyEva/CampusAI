package edu.campusai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.RagTypes.Source;
import edu.campusai.rag.TermExtractor.Term;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A version's first chunk owns its vocabulary. Chunk deletion invalidates a late model response. */
@Component
class MaterialTerms {
    private static final Logger LOG = LoggerFactory.getLogger(MaterialTerms.class);
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final TermExtractor extractor;
    private final boolean enabled;
    private final Set<Version> pending = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(24), task -> {
                Thread thread = new Thread(task, "campusai-course-terms");
                thread.setDaemon(true);
                return thread;
            });

    MaterialTerms(JdbcClient jdbc, ObjectMapper json, TermExtractor extractor,
                  @Value("${campusai.rag.auto-terms:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.json = json;
        this.extractor = extractor;
        this.enabled = enabled;
    }

    @PreDestroy
    void stop() { workers.shutdownNow(); }

    record Version(String id, int version) {}
    record View(int version, String status, List<Term> terms) {}
    private record Chunk(String id, String text) {}
    private record Vocabulary(String materialId, int version, String termsJson) {}

    // Enqueue identifiers after commit. Model I/O never holds a connection or delays an upload.
    void schedule(Material material) {
        if (!enabled || !material.parseStatus().equals("READY") || !extractor.configured()) return;
        var key = new Version(material.id(), material.version());
        if (!pending.add(key)) return;
        try {
            workers.execute(() -> {
                try {
                    index(key);
                } catch (RuntimeException | JsonProcessingException ex) {
                    LOG.warn("Term extraction skipped for {} v{} ({})", key.id(), key.version(), ex.getClass().getSimpleName());
                } finally {
                    pending.remove(key);
                }
            });
        } catch (RejectedExecutionException busy) {
            pending.remove(key);
            LOG.warn("Term extraction queue is full. Reprocess material {} to retry.", key.id());
        }
    }

    private void index(Version key) throws JsonProcessingException {
        if (stored(key).isPresent()) return;
        List<Chunk> chunks = jdbc.sql("""
                SELECT c.id, c.text FROM rag_chunk c JOIN rag_material m ON m.id=c.material_id
                WHERE c.material_id=? AND c.version=? AND m.version=c.version AND m.parse_status='READY'
                ORDER BY c.ordinal
                """).params(key.id(), key.version()).query(Chunk.class).list();
        if (chunks.isEmpty()) return;
        List<Term> terms = extractor.extract(chunks.stream().map(Chunk::text).toList());
        if (terms.isEmpty()) return;
        // Replacement/reprocess creates new chunk ids. Never upsert into a different version.
        jdbc.sql("""
                INSERT INTO rag_material_terms(first_chunk_id,terms_json)
                SELECT c.id, ? FROM rag_chunk c JOIN rag_material m ON m.id=c.material_id
                WHERE c.id=? AND c.ordinal=1 AND c.version=? AND c.version=m.version AND m.parse_status='READY'
                """).params(json.writeValueAsString(terms), chunks.get(0).id(), key.version()).update();
    }

    private Optional<String> stored(Version key) {
        return jdbc.sql("""
                SELECT t.terms_json FROM rag_material_terms t JOIN rag_chunk c ON c.id=t.first_chunk_id
                WHERE c.material_id=? AND c.version=? AND c.ordinal=1
                """).params(key.id(), key.version()).query(String.class).optional();
    }

    View describe(Material m) {
        Version key = new Version(m.id(), m.version());
        if (!enabled) return new View(m.version(), "disabled", List.of());
        if (!"READY".equals(m.parseStatus())) return new View(m.version(), "not_ready", List.of());
        try {
            List<Term> terms = stored(key).map(this::decode).orElse(List.of());
            String status = !terms.isEmpty() ? "ready" : pending.contains(key) ? "pending"
                    : extractor.configured() ? "empty" : "unconfigured";
            return new View(m.version(), status, terms);
        } catch (DataAccessException ex) {
            return new View(m.version(), "unavailable", List.of());
        }
    }

    private List<Term> decode(String data) {
        try {
            Term[] terms = json.readValue(data, Term[].class);
            if (terms != null && terms.length <= 12 && Arrays.stream(terms).allMatch(t -> t != null
                    && t.abbreviation() != null && t.chinese() != null && t.english() != null)) return List.of(terms);
        } catch (JsonProcessingException ignored) {
            // A bad optional index must not break ordinary keyword search.
        }
        return List.of();
    }

    TermMatches forSources(List<Source> sources) {
        if (!enabled || sources.isEmpty()) return TermMatches.EMPTY;
        long course = sources.get(0).courseId();
        try {
            var rows = jdbc.sql("""
                    SELECT c.material_id, c.version, t.terms_json FROM rag_material_terms t
                    JOIN rag_chunk c ON c.id=t.first_chunk_id JOIN rag_material m ON m.id=c.material_id
                    WHERE m.course_id=? AND m.published=TRUE AND m.parse_status='READY' AND m.version=c.version
                    """).param(course).query(Vocabulary.class).list();
            if (rows.isEmpty()) return TermMatches.EMPTY;
            Map<String, Integer> allowed = new HashMap<>();
            for (Source source : sources) {
                if (source.courseId() != course) return TermMatches.EMPTY;
                allowed.put(source.materialId(), source.version());
            }
            Map<String, List<Term>> byMaterial = new HashMap<>();
            for (Vocabulary row : rows) {
                if (allowed.getOrDefault(row.materialId(), -1) == row.version()) {
                    byMaterial.put(row.materialId(), decode(row.termsJson()));
                }
            }
            return new TermMatches(byMaterial);
        } catch (DataAccessException unavailable) {
            LOG.warn("Course term index unavailable. Falling back to ordinary search ({})",
                    unavailable.getClass().getSimpleName());
            return TermMatches.EMPTY;
        }
    }
}
