package edu.campusai.rag;

import edu.campusai.rag.RagTypes.FileData;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OfficePdfConverterTest {
    private static final FileData SOURCE = new FileData("课程.PPTX", new byte[]{1, 2, 3}, 1);
    @TempDir Path temp;

    @Test
    void validOutputUsesUniqueWorkDirectoriesProfilesAndStoredBytes() throws Exception {
        TestConverter converter = new TestConverter("pdf", 10);
        assertTrue(converter.convert(SOURCE, OfficeFormat.PPTX).length > 0);
        assertTrue(converter.convert(SOURCE, OfficeFormat.PPTX).length > 0);
        assertNotEquals(converter.workspaces.get(0), converter.workspaces.get(1));
        assertTrue(converter.workspaces.stream().noneMatch(Files::exists));
    }

    @Test
    void processFailureMissingAndInvalidOutputAreConversionErrors() throws Exception {
        for (String mode : List.of("nonzero", "missing", "invalid", "empty-pdf")) {
            TestConverter converter = new TestConverter(mode, 10);
            assertEquals(422, assertThrows(RagException.class,
                    () -> converter.convert(SOURCE, OfficeFormat.PPTX)).code(), mode);
            assertFalse(Files.exists(converter.workspaces.get(0)), mode);
        }
    }

    @Test
    void unavailableExecutableIsRecognizableAndReleasesSlot() {
        OfficePdfConverter converter = new OfficePdfConverter(temp.resolve("missing-soffice").toString(), 10, 1);
        for (int attempt = 0; attempt < 2; attempt++) {
            RagException error = assertThrows(RagException.class, () -> converter.convert(SOURCE, OfficeFormat.PPTX));
            assertEquals(503, error.code());
            assertEquals("Office 预览服务暂不可用，请联系管理员", error.getMessage());
        }
    }

    @Test
    void busyRequestStartsNoProcessAndTimeoutKillsChildAndCleansUp() throws Exception {
        TestConverter converter = new TestConverter("sleep", 2);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var active = executor.submit(() -> converter.convert(SOURCE, OfficeFormat.PPTX));
            ProcessHandle child = converter.awaitChild();
            RagException busy = assertThrows(RagException.class, () -> converter.convert(SOURCE, OfficeFormat.PPTX));
            assertEquals(503, busy.code());
            assertEquals("Office 预览繁忙，请稍后重试", busy.getMessage());
            assertEquals(1, converter.workspaces.size());
            ExecutionException timeout = assertThrows(ExecutionException.class, () -> active.get(10, TimeUnit.SECONDS));
            assertEquals(504, assertInstanceOf(RagException.class, timeout.getCause()).code());
            assertFalse(converter.process.isAlive());
            assertFalse(child.isAlive());
            assertFalse(Files.exists(converter.workspaces.get(0)));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void interruptedConversionReapsTheProcessTreeBeforeReturning() throws Exception {
        TestConverter converter = new TestConverter("sleep", 20);
        AtomicReference<Thread> worker = new AtomicReference<>();
        var executor = Executors.newSingleThreadExecutor();
        try {
            var interrupted = executor.submit(() -> {
                worker.set(Thread.currentThread());
                RagException failure = assertThrows(RagException.class, () -> converter.convert(SOURCE, OfficeFormat.PPTX));
                assertTrue(Thread.currentThread().isInterrupted());
                assertEquals(503, failure.code());
                return converter.process.isAlive();
            });
            ProcessHandle child = converter.awaitChild();
            worker.get().interrupt();
            assertFalse(interrupted.get(6, TimeUnit.SECONDS));
            assertFalse(child.isAlive());
            assertFalse(Files.exists(converter.workspaces.get(0)));
        } finally {
            executor.shutdownNow();
        }
    }

    private static final class TestConverter extends OfficePdfConverter {
        private final String mode;
        private final List<Path> workspaces = new ArrayList<>();
        private final CountDownLatch started = new CountDownLatch(1);
        private Process process;

        TestConverter(String mode, long timeout) {
            super("unused", timeout, 1);
            this.mode = mode;
        }

        @Override
        Process start(ProcessBuilder command) throws IOException {
            Path workspace = command.directory().toPath();
            workspaces.add(workspace);
            assertTrue(command.command().contains("-env:UserInstallation=" + workspace.resolve("profile").toUri().toASCIIString()));
            assertTrue(command.command().contains("--infilter=Impress MS PowerPoint 2007 XML"));
            assertTrue(command.command().contains("pdf:impress_pdf_Export"));
            for (String key : List.of("TMPDIR", "TEMP", "TMP", "XDG_CACHE_HOME")) {
                assertEquals(workspace.resolve("tmp").toString(), command.environment().get(key));
            }
            assertArrayEquals(SOURCE.bytes(), Files.readAllBytes(workspace.resolve("source.pptx")));
            Path output = workspace.resolve("pdf/source.pdf");
            if (mode.equals("pdf") || mode.equals("empty-pdf")) {
                try (PDDocument document = new PDDocument()) {
                    if (mode.equals("pdf")) document.addPage(new PDPage());
                    document.save(output.toFile());
                }
            }
            if (mode.equals("invalid")) Files.writeString(output, "%PDF-1.7 corrupted");
            process = Child.launch(workspace, mode);
            started.countDown();
            return process;
        }

        ProcessHandle awaitChild() throws InterruptedException {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                var child = process.descendants().findFirst();
                if (child.isPresent()) return child.get();
                Thread.sleep(25);
            }
            return fail("Fixture process did not start its child");
        }
    }

    public static class Child {
        static Process launch(Path workspace, String mode) throws IOException {
            String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
            String java = Path.of(System.getProperty("java.home"), "bin", executable).toString();
            return new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), Child.class.getName(), mode)
                    .directory(workspace.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        }

        public static void main(String[] args) throws Exception {
            if (args[0].equals("sleep")) launch(Path.of("."), "hold");
            if (args[0].equals("sleep") || args[0].equals("hold")) Thread.sleep(60_000);
            if (args[0].equals("nonzero")) System.exit(1);
        }
    }
}
