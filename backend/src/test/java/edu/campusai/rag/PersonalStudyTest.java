package edu.campusai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseRepository;
import edu.campusai.course.CourseRepository.ChapterSummary;
import edu.campusai.practice.CoursePractice;
import edu.campusai.practice.CoursePractice.Item;
import edu.campusai.practice.CoursePractice.Result;
import edu.campusai.rag.RagTypes.Material;
import edu.campusai.rag.RagTypes.Source;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Uses real BM25 and CoursePractice.wrong with in-memory snapshots, without a provider or database. */
class PersonalStudyTest {
    private static final Account STUDENT = new Account(7L, "student", "学生", "student");
    private static final String QUOTE = "残差连接通过恒等映射为梯度传播提供直接路径。";
    private static final Source SOURCE = new Source("chunk", "file", 1, 1, "讲义.pdf", QUOTE, 2, null, null, null);
    private static final Item WRONG = new Item("q", "残差连接使用什么映射？", List.of("随机映射", "恒等映射"),
            List.of("深层网络"), 0, 1, false, "题库说明");
    private static final Item FIXED = new Item("q", WRONG.prompt(), WRONG.options(), WRONG.chapterTitles(),
            1, 1, true, WRONG.explanation());
    private static final Result FAILED = attempt("older", WRONG);
    private static final Result PASSED = attempt("newer", FIXED);

    private List<ChapterSummary> chapters = List.of(
            new ChapterSummary(2, "卷积", 1), new ChapterSummary(3, "深层网络", 2));
    private List<Result> history = List.of(FAILED);
    private List<Material> files = List.of();
    private List<Source> sources = List.of(SOURCE);
    private boolean published = true;
    private int calls;
    private Runnable duringGeneration = () -> {};
    private ModelGateway.Generation answer = new ModelGateway.Generation(false, "", List.of(), "timeout");

    private static Result attempt(String id, Item item) {
        return new Result(id, "1", "课程", null, "全部章节", 100, "student",
                item.isCorrect() ? 1 : 0, 1, item.isCorrect() ? 100 : 0, List.of(item));
    }

    private final PersonalStudy study = new PersonalStudy(
            new CourseRepository(null) {
                @Override public Optional<List<ChapterSummary>> findVisibleChapters(Account actor, long course) {
                    return course == 1 ? Optional.of(chapters) : Optional.empty();
                }
            },
            new CoursePractice(null, null, null, null) {
                @Override public List<Result> history(Account actor, Long course) {
                    assertEquals(STUDENT, actor);
                    assertEquals(1L, course);
                    return history;
                }
            },
            new RagRepository(null) {
                @Override public List<Material> list(long course, boolean management) {
                    assertFalse(management);
                    return files;
                }

                @Override public List<Source> activeSources(long course) { return sources; }

                @Override public boolean allCurrent(long course, List<Source> checked) {
                    assertEquals(List.of(SOURCE), checked);
                    return published;
                }
            },
            new Bm25Engine(0.5),
            new ModelGateway("", "", "", 1, new ObjectMapper()) {
                @Override public Generation generate(String question, List<ModelEvidence> evidence) {
                    calls++;
                    assertEquals(List.of(new ModelEvidence("chunk", QUOTE)), evidence);
                    assertTrue(question.contains(WRONG.options().get(0)));
                    assertTrue(question.contains(WRONG.options().get(1)));
                    duringGeneration.run();
                    return answer;
                }
            }, new MaterialTerms(null, null, null, false));

    @Test
    void personalPlanPrioritizesCurrentMistakesAndSpendsExactlyTheBudget() {
        for (int minutes : List.of(10, 35, 36, 71, 119, 240)) {
            var plan = study.plan(STUDENT, 1, 14, minutes, "");
            assertEquals("personalized", plan.status());
            assertEquals(14, plan.days().size());
            var first = plan.days().get(0).tasks().get(0);
            assertEquals(3L, first.chapterId());
            assertTrue(first.title().contains("重做错题"));
            for (var day : plan.days()) {
                assertEquals(minutes, day.tasks().stream().mapToInt(PersonalStudy.Task::minutes).sum());
                assertTrue(day.tasks().stream().allMatch(task -> task.minutes() > 0 && task.minutes() <= 35));
            }
        }
        assertEquals(2L, study.plan(STUDENT, 1, 1, 10, "复习卷积").days().get(0).tasks().get(0).chapterId());
        assertEquals(0, calls);
    }

    @Test
    void latestAttemptSupersedesOldErrorAndAmbiguousTitlesStayUnassigned() {
        chapters = List.of(new ChapterSummary(2, "深层网络", 1), new ChapterSummary(3, "深层网络", 2));
        var ambiguous = study.plan(STUDENT, 1, 1, 10, "").days().get(0).tasks().get(0);
        assertNull(ambiguous.chapterId());
        history = List.of(PASSED, FAILED);
        assertTrue(study.mistakes(STUDENT, 1).items().isEmpty());
        assertTrue(study.plan(STUDENT, 1, 1, 90, "").days().get(0).tasks().stream()
                .noneMatch(task -> task.title().contains("重做错题")));
        assertEquals(404, assertThrows(RagException.class, () -> study.mistake(STUDENT, 1, "1:q")).code());
        assertEquals(0, calls);
    }

    @Test
    void noHistoryCanUsePublishedMaterialsAndEmptyCourseDoesNotInventTasks() {
        history = List.of();
        chapters = List.of();
        var empty = study.plan(STUDENT, 1, 1, 10, "");
        assertEquals("no_evidence", empty.status());
        assertTrue(empty.days().isEmpty());
        files = List.of(new Material("file", 1, "提纲.pdf", "READY", true, 1, 1, null));
        assertTrue(study.plan(STUDENT, 1, 1, 10, "").days().get(0).tasks().get(0).reason().contains("已发布"));
    }

    @Test
    void invalidRequestsAndOtherCourseKeysCannotGenerateAnswers() {
        var teacher = new Account(8L, "teacher", "教师", "teacher");
        assertEquals(403, assertThrows(RagException.class, () -> study.plan(teacher, 1, 2, 30, "")).code());
        assertEquals(404, assertThrows(RagException.class, () -> study.plan(STUDENT, 2, 2, 30, "")).code());
        assertEquals(400, assertThrows(RagException.class, () -> study.plan(STUDENT, 1, 15, 30, "")).code());
        assertEquals(400, assertThrows(RagException.class, () -> study.plan(STUDENT, 1, 1, 9, "")).code());
        assertEquals(404, assertThrows(RagException.class, () -> study.mistake(STUDENT, 1, "2:q")).code());
        assertEquals(0, calls);
    }

    @Test
    void analysisUsesServerOptionsAndOneGroundedClaimFromThisCourse() {
        sources = List.of(SOURCE, new Source("other", "file2", 2, 1, "other.pdf", QUOTE, 1, null, null, null));
        var claim = new ModelGateway.GroundedClaim("依据是恒等映射。", "chunk", QUOTE, 0, QUOTE.length());
        answer = new ModelGateway.Generation(true, claim.text(), List.of("chunk"), "generated", List.of(claim));
        var key = study.mistakes(STUDENT, 1).items().get(0).key();
        var analysis = study.mistake(STUDENT, 1, key);
        assertEquals(1, calls);
        assertEquals("generated", analysis.status());
        assertEquals("随机映射", analysis.selected());
        assertEquals("恒等映射", analysis.correct());
        assertTrue(analysis.analysis().contains(claim.text()));
        assertEquals(SOURCE, analysis.source());
        assertEquals(QUOTE, analysis.quote());
    }

    @Test
    void retainTeacherExplanationWhenNoEvidenceModelFailureOrInvalidCitation() {
        sources = List.of();
        var missing = study.mistake(STUDENT, 1, "1:q");
        assertEquals("no_evidence", missing.status());
        assertNull(missing.source());
        assertEquals(WRONG.explanation(), missing.analysis());
        assertEquals(0, calls);
        sources = List.of(SOURCE);
        var fallback = study.mistake(STUDENT, 1, "1:q");
        assertEquals("extractive", fallback.status());
        assertEquals(QUOTE, fallback.quote());
        var bad = new ModelGateway.GroundedClaim("错误说明", "chunk", "并非原文", 0, 4);
        answer = new ModelGateway.Generation(true, bad.text(), List.of("chunk"), "generated", List.of(bad));
        var invalid = study.mistake(STUDENT, 1, "1:q");
        assertEquals("extractive", invalid.status());
        assertEquals(WRONG.explanation(), invalid.analysis());
        assertEquals(2, calls);
    }

    @Test
    void unpublishingOrCorrectingDuringGenerationInvalidatesAnalysis() {
        duringGeneration = () -> published = false;
        assertEquals(409, assertThrows(RagException.class, () -> study.mistake(STUDENT, 1, "1:q")).code());
        published = true;
        duringGeneration = () -> history = List.of(PASSED, FAILED);
        assertEquals(409, assertThrows(RagException.class, () -> study.mistake(STUDENT, 1, "1:q")).code());
    }
}
