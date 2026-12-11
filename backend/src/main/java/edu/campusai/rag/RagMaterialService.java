package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseManagement;
import edu.campusai.rag.RagRepository.FileStart;
import edu.campusai.rag.RagRepository.MaterialState;
import edu.campusai.rag.RagTypes.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Isolation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class RagMaterialService {
    public static final String PARSER_VERSION = "office-v2-smartcn-v1";
    private static final int FILE_PART_SIZE = 256 * 1024;
    private static final int MAX_UNVERSIONED_REPROCESS_ATTEMPTS = 3;
    private final RagAccess access;
    private final RagRepository repository;
    private final DocumentParser parser;
    private final Bm25Engine engine;
    private final RagChapterLinks chapters;
    private final CourseManagement courses;
    private final TransactionTemplate writeTransaction;

    public RagMaterialService(RagAccess access, RagRepository repository, DocumentParser parser, Bm25Engine engine,
                              RagChapterLinks chapters, CourseManagement courses,
                              PlatformTransactionManager transactionManager) {
        this.access = access;
        this.repository = repository;
        this.parser = parser;
        this.engine = engine;
        this.chapters = chapters;
        this.courses = courses;
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.writeTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public List<Material> list(Account account, long courseId) {
        return list(account, courseId, null);
    }

    public List<Material> list(Account account, long courseId, Long chapterId) {
        access.read(account, courseId);
        chapters.requireChapter(courseId, chapterId);
        return repository.list(courseId, !account.role().equals("student"), chapterId);
    }

    public Material detail(Account account, long courseId, String id) {
        access.read(account, courseId);
        Material material = repository.material(courseId, id);
        if (account.role().equals("student") && (!material.published() || !material.parseStatus().equals("READY"))) {
            throw new RagException(404, "资料不存在或尚未发布");
        }
        return material;
    }

    public Material upload(Account account, long courseId, String filename, byte[] content) {
        return upload(account, courseId, filename, content, null);
    }

    public Material upload(Account account, long courseId, String filename, byte[] content, Long chapterId) {
        return uploadFrom(account, courseId, filename, () -> content, chapterId);
    }

    Material uploadFrom(Account account, long courseId, String filename, Supplier<byte[]> readContent, Long chapterId) {
        requireOutsideTransaction();
        access.manage(account, courseId);
        byte[] content = readContent.get();
        chapters.requireChapter(courseId, chapterId);
        validateUpload(filename, content);
        String digest = sha(content);
        ParsedMaterial parsed = parse(filename, content);

        String id = UUID.randomUUID().toString();
        int version = 1;
        return writeTransaction.execute(transaction -> {
            // The course lock orders this commit against concurrent course deletion.
            courses.managedForUpdate(account, courseId);
            chapters.requireChapterForWrite(courseId, chapterId);
            repository.create(id, courseId, filename, content, digest, version, PARSER_VERSION,
                    parsed.status(), parsed.errorMessage());
            chapters.assign(id, chapterId);
            insertChunks(id, version, parsed.chunks());
            return repository.material(courseId, id);
        });
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material assignChapter(Account account, long courseId, String id, Long chapterId, int expectedVersion) {
        access.manage(account, courseId);
        checkVersion(repository.lockVersion(courseId, id), expectedVersion);
        chapters.requireChapterForWrite(courseId, chapterId);
        chapters.assign(id, chapterId);
        return repository.material(courseId, id);
    }

    public Material replace(Account account, long courseId, String id, String filename, byte[] content) {
        return replace(account, courseId, id, filename, content, null);
    }

    public Material replace(Account account, long courseId, String id, String filename, byte[] content, Integer expectedVersion) {
        requireOutsideTransaction();
        access.manage(account, courseId);
        validateUpload(filename, content);
        MaterialState state = repository.materialState(courseId, id, false);
        checkVersion(state.version(), expectedVersion);
        PreparedMaterial prepared = prepare(state, filename, content);
        try {
            return saveChange(account, courseId, id, expectedVersion, prepared, true);
        } catch (MaterialVersionChanged ex) {
            if (expectedVersion != null || prepared.parsed() != null) throw ex;
        }
        // The identical file was replaced before the no-op could commit. Parse the requested bytes once.
        access.manage(account, courseId);
        PreparedMaterial replacement = new PreparedMaterial(filename, content, prepared.digest(), parse(filename, content));
        return saveChange(account, courseId, id, null, replacement, true);
    }

    public Material reprocess(Account account, long courseId, String id) {
        return reprocess(account, courseId, id, null);
    }

    public Material reprocess(Account account, long courseId, String id, Integer expectedVersion) {
        requireOutsideTransaction();
        int attempts = expectedVersion == null ? MAX_UNVERSIONED_REPROCESS_ATTEMPTS : 1;
        for (int attempt = 1; ; attempt++) {
            access.manage(account, courseId);
            MaterialState state = repository.materialState(courseId, id, false);
            checkVersion(state.version(), expectedVersion);
            try {
                FileData source = readFile(account, courseId, id, state.version());
                PreparedMaterial prepared = prepare(state, source.filename(), source.bytes());
                return saveChange(account, courseId, id, source.version(), prepared, false);
            } catch (MaterialVersionChanged ex) {
                if (attempt >= attempts) throw ex;
            }
        }
    }

    private PreparedMaterial prepare(MaterialState state, String filename, byte[] content) {
        String digest = sha(content);
        ParsedMaterial parsed = matchesReadyFile(state, filename, digest) ? null : parse(filename, content);
        return new PreparedMaterial(filename, content, digest, parsed);
    }

    private Material saveChange(Account account, long courseId, String id, Integer expectedVersion,
                                PreparedMaterial prepared, boolean replacing) {
        return writeTransaction.execute(transaction -> {
            access.manage(account, courseId);
            MaterialState current = repository.materialState(courseId, id, true);
            checkVersion(current.version(), expectedVersion);
            if (matchesReadyFile(current, prepared.filename(), prepared.digest())) {
                return repository.material(courseId, id);
            }
            if (prepared.parsed() == null) {
                throw new MaterialVersionChanged();
            }
            int version = current.version() + 1;
            if (replacing) {
                repository.beginReplacement(id, prepared.filename(), prepared.content(), prepared.digest(), version, PARSER_VERSION);
            } else {
                repository.beginReprocessing(id, prepared.digest(), version, PARSER_VERSION);
            }
            repository.clearChunks(id);
            ParsedMaterial parsed = prepared.parsed();
            insertChunks(id, version, parsed.chunks());
            repository.finish(id, parsed.status(), parsed.errorMessage());
            return repository.material(courseId, id);
        });
    }

    private static boolean matchesReadyFile(MaterialState state, String filename, String digest) {
        return state.parseStatus().equals("READY") && state.sha256().equals(digest)
                && state.filename().equals(filename) && state.parserVersion().equals(PARSER_VERSION);
    }

    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("File preparation must start outside a database transaction");
        }
    }

    private record PreparedMaterial(String filename, byte[] content, String digest, ParsedMaterial parsed) {}

    private ParsedMaterial parse(String filename, byte[] content) {
        try {
            List<DocumentParser.ParsedChunk> chunks = parser.parse(filename, content);
            if (chunks.stream().allMatch(chunk -> engine.tokenize(chunk.text()).isEmpty())) {
                throw new DocumentParser.ParsingException("资料没有可用于检索的文本词项");
            }
            return new ParsedMaterial("READY", chunks, null);
        } catch (DocumentParser.ParsingException ex) {
            return new ParsedMaterial("FAILED", List.of(), ex.getMessage());
        }
    }

    private void insertChunks(String materialId, int version, List<DocumentParser.ParsedChunk> chunks) {
        for (int i = 0; i < chunks.size(); i++) {
            String key = materialId + ":" + version + ":" + i;
            String chunkId = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
            repository.insertChunk(chunkId, materialId, version, i + 1, chunks.get(i));
        }
    }

    private record ParsedMaterial(String status, List<DocumentParser.ParsedChunk> chunks, String errorMessage) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material publish(Account account, long courseId, String id, boolean published) {
        return publish(account, courseId, id, published, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Material publish(Account account, long courseId, String id, boolean published, Integer expectedVersion) {
        access.manage(account, courseId);
        MaterialState state = repository.materialState(courseId, id, true);
        checkVersion(state.version(), expectedVersion);
        if (published && !state.parseStatus().equals("READY")) {
            throw new RagException(409, "资料解析失败或尚未就绪，不能发布");
        }
        repository.publish(id, published);
        return repository.material(courseId, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Account account, long courseId, String id) {
        delete(account, courseId, id, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Account account, long courseId, String id, Integer expectedVersion) {
        access.manage(account, courseId);
        checkVersion(repository.lockVersion(courseId, id), expectedVersion);
        repository.delete(id);
    }

    public FileData file(Account account, long courseId, String id) {
        return file(account, courseId, id, null);
    }

    public FileData file(Account account, long courseId, String id, Integer expectedVersion) {
        access.read(account, courseId);
        return readFile(account, courseId, id, expectedVersion);
    }

    private FileData readFile(Account account, long courseId, String id, Integer expectedVersion) {
        boolean student = account.role().equals("student");
        FileStart start = repository.fileStart(courseId, id, expectedVersion, student, FILE_PART_SIZE);
        requireReadableFile(student, start.published(), start.parseStatus());
        checkVersion(start.version(), expectedVersion);
        byte[] firstPart = start.firstPart();
        if (firstPart.length == start.sizeBytes()) {
            return new FileData(start.filename(), firstPart, start.version());
        }

        // Read bounded pieces without holding a row lock or holding a connection between reads.
        // Every part is pinned to the same file version.
        byte[] bytes = Arrays.copyOf(firstPart, start.sizeBytes());
        for (int offset = firstPart.length; offset < bytes.length; offset += FILE_PART_SIZE) {
            int length = Math.min(FILE_PART_SIZE, bytes.length - offset);
            byte[] part = repository.filePart(courseId, id, start.version(), student, offset, length).orElse(null);
            if (part == null || part.length != length) {
                verifyFileCurrent(account, courseId, id, student, start.version());
                throw new MaterialVersionChanged();
            }
            System.arraycopy(part, 0, bytes, offset, length);
        }
        verifyFileCurrent(account, courseId, id, student, start.version());
        return new FileData(start.filename(), bytes, start.version());
    }

    private void verifyFileCurrent(Account account, long courseId, String id, boolean student, int version) {
        access.read(account, courseId);
        MaterialState current = repository.materialState(courseId, id, false);
        requireReadableFile(student, current.published(), current.parseStatus());
        checkVersion(current.version(), version);
    }

    private static void requireReadableFile(boolean student, boolean published, String parseStatus) {
        if (student && (!published || !parseStatus.equals("READY"))) {
            throw new RagException(404, "资料不存在或尚未发布");
        }
    }

    static void checkVersion(int version, Integer expectedVersion) {
        if (expectedVersion != null && expectedVersion < 1) throw new RagException(400, "资料版本必须是正整数");
        if (expectedVersion != null && version != expectedVersion) {
            throw new MaterialVersionChanged();
        }
    }

    private static final class MaterialVersionChanged extends RagException {
        private MaterialVersionChanged() {
            super(409, "资料已更新，请刷新并核对新版本后重试");
        }
    }

    private static void validateUpload(String filename, byte[] content) {
        if (filename == null || filename.isBlank() || filename.length() > 180
                || filename.contains("/") || filename.contains("\\") || filename.chars().anyMatch(Character::isISOControl)) {
            throw new RagException(400, "文件名为空、过长或含非法字符");
        }
        if (content == null || content.length == 0 || content.length > DocumentParser.MAX_FILE_BYTES) {
            throw new RagException(400, "请选择不超过 10MB 的非空资料文件");
        }
    }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
