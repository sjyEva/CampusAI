package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseRepository;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.RagTypes.SearchHit;
import edu.campusai.rag.RagTypes.Source;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Student-only, read-only views assembled from one course or a student's own saved answer. */
@Service
class StudyMaterials {
    private static final int LIMIT = 10;
    // Covers and timetable pages do not count as knowledge. Inspect a wider bounded
    // sample for quizzes, then pass only the screened sentences to the model.
    private static final int QUIZ_CHUNKS = 40;
    private final RagMaterialService materials;
    private final RagRepository repository;
    private final CourseRepository courses;
    private final QaHistoryService history;
    private final StudyDrafts drafts;

    StudyMaterials(RagMaterialService materials, RagRepository repository, CourseRepository courses,
                   QaHistoryService history, StudyDrafts drafts) {
        this.materials = materials;
        this.repository = repository;
        this.courses = courses;
        this.history = history;
        this.drafts = drafts;
    }

    Object questionNotes(Account student, long courseId, String questionId) {
        var detail = history.detail(student, courseId, questionId, false);
        var answer = detail.result();
        if ("sources_changed".equals(answer.status())) throw changed();
        List<Source> evidence = answer.citations().isEmpty()
                ? answer.evidence().stream().map(SearchHit::source).toList() : answer.citations();
        var result = drafts.cards(evidence, Map.of(), "notes", detail.summary().question(), false);
        if (!repository.allCurrent(courseId, evidence)) throw changed();
        return result;
    }

    Object review(Account student, long courseId, String action, Long chapterId, String materialId) {
        var chapters = courses.findVisibleChapters(student, courseId)
                .orElseThrow(() -> new RagException(404, "课程不可见"));
        var order = new LinkedHashMap<Long, Integer>();
        var titles = new HashMap<Long, String>();
        for (var chapter : chapters) {
            order.put(chapter.id(), order.size());
            titles.put(chapter.id(), chapter.title());
        }
        var files = materials.list(student, courseId, chapterId).stream()
                .filter(m -> materialId == null || m.id().equals(materialId))
                .sorted(Comparator.comparingInt(m -> order.getOrDefault(m.chapterId(), order.size()))).toList();
        if (files.isEmpty() && materialId != null) throw new RagException(404, "当前范围没有这份已发布资料");
        List<Material> sample = new ArrayList<>();
        // Spread a large syllabus across the sample, rather than always taking the first ten uploads.
        for (int i = 0; i < Math.min(LIMIT, files.size()); i++) {
            sample.add(files.get(files.size() <= LIMIT ? i : (int) Math.round(i * (files.size() - 1.0) / (LIMIT - 1))));
        }
        var chapterTitles = new LinkedHashMap<String, String>();
        for (Material file : sample) chapterTitles.put(file.id(), titles.getOrDefault(file.chapterId(), ""));
        int limit = "quiz".equals(action) ? QUIZ_CHUNKS : LIMIT;
        var sources = new ArrayList<>(repository.sampleSources(courseId, sample, limit));
        if (sources.size() != Math.min(limit, sample.stream().mapToInt(Material::chunkCount).sum())) throw changed();
        var ids = new ArrayList<>(chapterTitles.keySet());
        sources.sort(Comparator.comparingInt(s -> ids.indexOf(s.materialId())));
        boolean partial = files.stream().mapToLong(Material::chunkCount).sum() > sources.size();
        Object result = "quiz".equals(action) ? drafts.quiz(sources)
                : drafts.cards(sources, chapterTitles, action, "", partial);
        if (!repository.allCurrent(courseId, sources)) throw changed();
        if (chapterId != null || !sources.isEmpty()) {
            var live = materials.list(student, courseId, chapterId).stream()
                    .collect(Collectors.toMap(Material::id, Function.identity()));
            for (Material file : sample) {
                if (!file.equals(live.get(file.id()))) throw changed();
            }
        }
        return result;
    }

    private static RagException changed() {
        return new RagException(409, "资料已更新、移动或下架，请刷新后重试");
    }
}
