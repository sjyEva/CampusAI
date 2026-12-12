package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import org.apache.pdfbox.Loader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

@Component
class MaterialPdfPages {
    private static final int MIB = 1024 * 1024;
    private static final String BUSY = "资料预览繁忙，请稍后重试";
    private final RagMaterialService materials;
    private final OfficePdfConverter converter;
    private final Semaphore nativeLoads = new Semaphore(2);
    private final Semaphore officeLoads;
    private final Semaphore renders = new Semaphore(2);
    private final PreviewCache<Version, byte[]> documents = new PreviewCache<>(32 * MIB, 8, pdf -> pdf.length);
    private final PreviewCache<PageKey, Page> pages = new PreviewCache<>(16 * MIB, 64, page -> page.jpeg().length);

    MaterialPdfPages(RagMaterialService materials, OfficePdfConverter converter,
                     @Value("${campusai.office-preview.parallelism}") int officeParallelism) {
        this.materials = materials;
        this.converter = converter;
        this.officeLoads = new Semaphore(officeParallelism);
    }

    record Page(int count, byte[] jpeg) {}
    private record Version(long course, String material, int number) {}
    private record PageKey(Version version, int number) {}

    Page render(Account actor, long course, String id, int version, int pageNumber) {
        if (pageNumber < 1 || pageNumber > DocumentParser.MAX_PDF_PAGES) {
            throw new RagException(400, "预览页码超出范围");
        }
        String filename = materials.previewFilename(actor, course, id, version);
        var sourceKey = new Version(course, id, version);
        var pageKey = new PageKey(sourceKey, pageNumber);
        Page cached = pages.get(pageKey);
        if (cached != null) return cached;

        byte[] pdf;
        if (PdfFirstPages.supports(filename)) {
            pdf = documents.load(sourceKey, nativeLoads, () -> materials.file(actor, course, id, version).bytes());
        } else {
            OfficeFormat format = OfficeFormat.of(filename);
            pdf = documents.load(sourceKey, officeLoads,
                    () -> converter.convert(materials.file(actor, course, id, version), format));
        }
        return pages.load(pageKey, renders, () -> renderPage(pdf, pageNumber));
    }

    private Page renderPage(byte[] pdf, int pageNumber) {
        try (var document = Loader.loadPDF(pdf)) {
            int count = document.getNumberOfPages();
            if (document.isEncrypted() || count == 0 || count > DocumentParser.MAX_PDF_PAGES) {
                throw new RagException(422, "无法预览这份 PDF，请确认文件无加密且不超过 200 页");
            }
            if (pageNumber > count) throw new RagException(400, "预览页码超出范围");
            return new Page(count, PdfFirstPages.renderPage(document, pageNumber - 1));
        } catch (IOException | IllegalArgumentException failure) {
            throw new RagException(422, "PDF 页面无法渲染");
        }
    }

    private static final class PreviewCache<K, V> {
        private final int byteLimit;
        private final int entryLimit;
        private final ToIntFunction<V> weight;
        private final LinkedHashMap<K, V> entries = new LinkedHashMap<>(16, .75f, true);
        private final Set<K> loading = new HashSet<>();
        private int bytes;

        PreviewCache(int byteLimit, int entryLimit, ToIntFunction<V> weight) {
            this.byteLimit = byteLimit;
            this.entryLimit = entryLimit;
            this.weight = weight;
        }

        synchronized V get(K key) { return entries.get(key); }

        V load(K key, Semaphore permits, Supplier<V> loader) {
            synchronized (this) {
                V cached = entries.get(key);
                if (cached != null) return cached;
                // Keep one loader per key without waiting on JDBC, conversion or rendering.
                if (loading.contains(key) || !permits.tryAcquire()) throw new RagException(503, BUSY);
                loading.add(key);
            }
            try {
                V value = loader.get();
                store(key, value);
                return value;
            } finally {
                synchronized (this) {
                    loading.remove(key);
                    permits.release();
                }
            }
        }

        private synchronized void store(K key, V value) {
            int size = weight.applyAsInt(value);
            if (size > byteLimit) return;
            entries.put(key, value);
            bytes += size;
            var oldest = entries.values().iterator();
            while (bytes > byteLimit || entries.size() > entryLimit) {
                bytes -= weight.applyAsInt(oldest.next());
                oldest.remove();
            }
        }
    }
}
