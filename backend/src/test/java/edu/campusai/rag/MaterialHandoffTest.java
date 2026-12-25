package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseManagement;
import edu.campusai.rag.RagTypes.Source;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:material_handoff;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa", "spring.datasource.password=", "campusai.dev-password=Material-Test",
        "campusai.rag.model.base-url=", "campusai.rag.model.name=", "campusai.rag.model.api-key="
})
class MaterialHandoffTest {
    private static final Account TEACHER = new Account(1, "teacher", "教师", "teacher");
    private static final Account STUDENT = new Account(2, "student", "学生", "student");
    @Autowired RagMaterialService materials;
    @Autowired RagPreviewService previews;
    @Autowired CourseManagement courses;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void v3TextUpgradeRequiresRepublicationAndReassemblesLineNineFromOriginalFile() {
        String content = "标题\n\n\n\n\n\n\n\n" + "第九行保留相同的句子。  ".repeat(160) + "\n\t末行\n";
        byte[] original = ("\uFEFF" + content.replace("\n", "\r\n")).getBytes(StandardCharsets.UTF_8);
        String id = materials.upload(TEACHER, 1, "讲义.TXT", original).id();
        materials.publish(TEACHER, 1, id, true, 1);
        var old = pages(id, 1);
        jdbc.sql("UPDATE rag_material SET parser_version='office-v3-smartcn-v1' WHERE id=?").param(id).update();
        jdbc.sql("UPDATE rag_chunk SET text='旧分片' WHERE material_id=?").param(id).update();
        var rebuilt = materials.reprocess(TEACHER, 1, id, 1);
        assertEquals(2, rebuilt.version());
        assertFalse(rebuilt.published());
        assertEquals(404, assertThrows(RagException.class, () -> pages(id, 2)).code());
        materials.publish(TEACHER, 1, id, true, 2);
        assertEquals(409, assertThrows(RagException.class, () -> pages(id, 1)).code());
        assertArrayEquals(original, materials.file(STUDENT, 1, id, 2).bytes());
        List<Source> current = pages(id, 2);
        assertTrue(current.stream().filter(s -> s.paragraphStart() == 9).count() > 1);
        var oldIds = old.stream().map(Source::chunkId).collect(Collectors.toSet());
        StringBuilder actual = new StringBuilder();
        int line = 1;
        for (var source : current) {
            assertFalse(oldIds.contains(source.chunkId()));
            actual.append("\n".repeat(source.paragraphStart() - line)).append(source.text());
            line = source.paragraphEnd();
        }
        assertEquals(content, actual.toString());
        assertEquals(2, materials.reprocess(TEACHER, 1, id, 2).version());
        assertEquals(current, pages(id, 2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"xls", "xlsx"})
    void spreadsheetPagingKeepsCachedFormulaResultSheetNameAndLongCellBoundaries(String format) throws Exception {
        String longValue = "分片后仍属同一个单元格😀".repeat(180);
        var bytes = new ByteArrayOutputStream();
        try (Workbook workbook = format.equals("xls") ? new HSSFWorkbook() : new XSSFWorkbook()) {
            var scores = workbook.createSheet("成绩");
            var input = scores.createRow(0).createCell(0);
            input.setCellValue(7);
            var formula = scores.createRow(1).createCell(1);
            formula.setCellFormula("A1*2");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(formula);
            input.setCellValue(8); // The saved result is still 14.
            var notes = workbook.createSheet("备注");
            notes.createRow(7).createCell(6).setCellValue(longValue);
            notes.createRow(8).createCell(7).setCellValue("下一格");
            workbook.write(bytes);
        }
        String id = materials.upload(TEACHER, 1, "练习." + format, bytes.toByteArray()).id();
        materials.publish(TEACHER, 1, id, true, 1);
        var rows = pages(id, 1);
        assertEquals("成绩", rows.get(0).sheetName());
        assertEquals("A1: 8\nB2: 14", rows.get(0).text());
        var split = rows.subList(1, rows.size() - 1);
        assertTrue(split.size() > 1);
        assertTrue(split.stream().allMatch(s -> "备注".equals(s.sheetName()) && "G8".equals(s.cellRange())));
        assertEquals("G8: " + longValue, split.stream().map(Source::text).collect(Collectors.joining()));
        assertEquals("H9: 下一格", rows.get(rows.size() - 1).text());
    }

    @Test
    void movingMaterialOutOfDeletingChapterWaitsForCourseLock() throws Exception {
        var from = courses.chapter(TEACHER, 1, null, new CourseManagement.ChapterForm("待删除", 100));
        String id = materials.upload(TEACHER, 1, "章节.txt", "课程讲义".getBytes(StandardCharsets.UTF_8), from.id()).id();
        var worker = Executors.newSingleThreadExecutor();
        try {
            var move = new TransactionTemplate(transactions).execute(transaction -> {
                courses.managedForUpdate(TEACHER, 1);
                long owner = jdbc.sql("SELECT SESSION_ID()").query(Long.class).single();
                var result = worker.submit(() -> assertThrows(RagException.class,
                        () -> materials.assignChapter(TEACHER, 1, id, null, 1)).code());
                // Wait for H2 to report an actual blocked transaction instead of timing a sleep.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (jdbc.sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID=?")
                        .param(owner).query(Integer.class).single() == 0) {
                    assertFalse(result.isDone(), "资料移动没有等待课程行锁");
                    assertTrue(System.nanoTime() < deadline, "未观察到阻塞的移动事务");
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                }
                courses.deleteChapter(TEACHER, 1, from.id());
                return result;
            });
            assertNotNull(move);
            assertEquals(404, move.get(5, TimeUnit.SECONDS));
            assertEquals(404, assertThrows(RagException.class, () -> materials.detail(TEACHER, 1, id)).code());
        } finally {
            worker.shutdownNow();
        }
    }

    private List<Source> pages(String id, int version) {
        var sources = new ArrayList<Source>();
        var seen = new HashSet<String>();
        Integer offset = 0;
        do {
            var page = previews.preview(STUDENT, 1, id, version, offset, 1);
            assertEquals(1, page.sources().size());
            var source = page.sources().get(0);
            assertTrue(seen.add(source.chunkId()));
            assertEquals(version, source.version());
            sources.add(source);
            offset = page.nextOffset();
        } while (offset != null);
        return sources;
    }
}
