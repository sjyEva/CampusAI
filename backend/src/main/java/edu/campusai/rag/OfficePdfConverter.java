package edu.campusai.rag;

import edu.campusai.rag.RagTypes.FileData;
import org.apache.pdfbox.Loader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
class OfficePdfConverter {
    private static final Logger log = LoggerFactory.getLogger(OfficePdfConverter.class);
    private static final long MAX_PDF_BYTES = 32L * 1024 * 1024;
    private static final String UNAVAILABLE = "Office 预览服务暂不可用，请联系管理员";
    private static final String INVALID_OUTPUT = "Office 文件转换失败或未生成有效 PDF，请检查原件";
    private final String executable;
    private final long timeoutSeconds;
    private final Semaphore slots;

    OfficePdfConverter(@Value("${campusai.office-preview.executable}") String executable,
                       @Value("${campusai.office-preview.timeout-seconds}") long timeoutSeconds,
                       @Value("${campusai.office-preview.parallelism}") int parallelism) {
        if (timeoutSeconds < 1 || parallelism < 1) {
            throw new IllegalArgumentException("Office 预览的超时和并发数必须是正整数");
        }
        this.executable = executable;
        this.timeoutSeconds = timeoutSeconds;
        this.slots = new Semaphore(parallelism);
    }

    byte[] convert(FileData file, OfficeFormat format) {
        if (!slots.tryAcquire()) throw new RagException(503, "Office 预览繁忙，请稍后重试");
        Path workspace = null;
        Process process = null;
        Set<ProcessHandle> children = new LinkedHashSet<>();
        boolean interrupted = false;
        try {
            workspace = Files.createTempDirectory("campusai-office-");
            Path profile = workspace.resolve("profile");
            initializeProfile(profile);
            Path output = Files.createDirectory(workspace.resolve("pdf"));
            String temporaryDirectory = Files.createDirectory(workspace.resolve("tmp")).toString();
            Path source = Files.write(workspace.resolve(format.sourceName()), file.bytes());
            ProcessBuilder command = new ProcessBuilder(executable,
                    "-env:UserInstallation=" + profile.toUri().toASCIIString(),
                    "--headless", "--nologo", "--norestore", "--nodefault",
                    format.importOption(), "--convert-to", format.exportFilter(), "--outdir", output.toString(), source.toString())
                    .directory(workspace.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectErrorStream(true);
            for (String key : new String[]{"TMPDIR", "TEMP", "TMP", "XDG_CACHE_HOME"}) {
                command.environment().put(key, temporaryDirectory);
            }
            command.environment().putIfAbsent("FC_LANG", "zh-cn");
            process = start(command);
            process.getOutputStream().close();
            if (!waitForConversion(process, children)) {
                throw new RagException(504, "Office 文件转换超时，请重试");
            }
            if (process.exitValue() != 0) {
                log.warn("LibreOffice conversion exited with code {}", process.exitValue());
                throw new RagException(422, INVALID_OUTPUT);
            }
            return readPdf(output.resolve("source.pdf"));
        } catch (InterruptedException ex) {
            interrupted = true;
            throw new RagException(503, "Office 文件转换已中断，请重试");
        } catch (IOException ex) {
            log.warn("Office preview could not stage files or run LibreOffice", ex);
            throw new RagException(503, UNAVAILABLE);
        } finally {
            try {
                if (process != null) terminate(process, children);
            } finally {
                try {
                    if (workspace != null) FileSystemUtils.deleteRecursively(workspace);
                } catch (IOException ex) {
                    log.warn("Failed to clean up Office preview workspace", ex);
                } finally {
                    slots.release();
                    if (interrupted) Thread.currentThread().interrupt();
                }
            }
        }
    }

    Process start(ProcessBuilder command) throws IOException { return command.start(); }

    private static void initializeProfile(Path profile) throws IOException {
        Path user = Files.createDirectories(profile.resolve("user"));
        Files.writeString(user.resolve("registrymodifications.xcu"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <oor:items xmlns:oor="http://openoffice.org/2001/registry">
                  <item oor:path="/org.openoffice.Office.Common/Security/Scripting">
                    <prop oor:name="MacroSecurityLevel" oor:op="fuse"><value>3</value></prop>
                  </item>
                </oor:items>
                """);
    }

    private static byte[] readPdf(Path pdf) {
        try {
            if (!Files.isRegularFile(pdf, LinkOption.NOFOLLOW_LINKS)) throw new RagException(422, INVALID_OUTPUT);
            if (Files.size(pdf) > MAX_PDF_BYTES) throw new RagException(422, "Office 预览 PDF 超过 32 MB，请拆分后重试");
            try (var document = Loader.loadPDF(pdf.toFile())) {
                if (document.isEncrypted() || document.getNumberOfPages() < 1) throw new RagException(422, INVALID_OUTPUT);
            }
            return Files.readAllBytes(pdf);
        } catch (IOException ex) {
            throw new RagException(422, INVALID_OUTPUT);
        }
    }

    private boolean waitForConversion(Process process, Set<ProcessHandle> children) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        long remaining = deadline - System.nanoTime();
        while (remaining > 0) {
            // Retain handles when the launcher exits before its child processes.
            process.descendants().forEach(children::add);
            if (process.waitFor(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(200)), TimeUnit.NANOSECONDS)) return true;
            remaining = deadline - System.nanoTime();
        }
        return false;
    }

    private static void terminate(Process process, Set<ProcessHandle> children) {
        process.descendants().forEach(children::add);
        children.removeIf(child -> !child.isAlive());
        if (!process.isAlive() && children.isEmpty()) return;
        Set<ProcessHandle> active = new LinkedHashSet<>();
        active.add(process.toHandle());
        active.addAll(children);
        try {
            // The LibreOffice launcher can forward termination and reap its children.
            process.destroy();
            if (!waitForExit(active, 500)) {
                process.descendants().forEach(active::add);
                active.forEach(ProcessHandle::destroyForcibly);
                if (!waitForExit(active, 1500)) log.warn("Some LibreOffice processes did not exit after termination");
            }
        } catch (InterruptedException ex) {
            active.forEach(ProcessHandle::destroyForcibly);
            Thread.currentThread().interrupt();
        } catch (ExecutionException ex) {
            active.forEach(ProcessHandle::destroyForcibly);
            log.warn("Could not confirm that all LibreOffice processes exited", ex);
        }
    }

    private static boolean waitForExit(Set<ProcessHandle> processes, long milliseconds)
            throws InterruptedException, ExecutionException {
        var exits = processes.stream().map(ProcessHandle::onExit).toArray(CompletableFuture<?>[]::new);
        try {
            CompletableFuture.allOf(exits).get(milliseconds, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException ex) {
            return false;
        }
    }
}
