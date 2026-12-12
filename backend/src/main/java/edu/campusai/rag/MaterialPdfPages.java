package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import org.apache.pdfbox.Loader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.concurrent.Semaphore;

@Component
class MaterialPdfPages {
    private static final int MAX_CACHE_BYTES = 48 * 1024 * 1024;
    private static final int MAX_CACHED_DOCUMENTS = 8;
    private final RagMaterialService materials;
    private final OfficePdfConverter converter;
    private final Semaphore renders = new Semaphore(2);
    private final LinkedHashMap<Key, byte[]> documents = new LinkedHashMap<>(16, .75f, true);
    private int cachedBytes;

    MaterialPdfPages(RagMaterialService materials, OfficePdfConverter converter) {
        this.materials = materials;
        this.converter = converter;
    }

    record Page(int count, byte[] jpeg) {}
    private record Key(long course, String material, int version) {}

    Page render(Account actor, long course, String id, int version, int pageNumber) {
        if (pageNumber < 1 || pageNumber > DocumentParser.MAX_PDF_PAGES) {
            throw new RagException(400, "预览页码超出范围");
        }
        var material = materials.detail(actor, course, id);
        RagMaterialService.checkVersion(material.version(), version);
        if (!renders.tryAcquire()) throw new RagException(503, "资料预览繁忙，请稍后重试");
        try {
            byte[] pdf = pdf(actor, new Key(course, id, version));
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
        } finally {
            renders.release();
        }
    }

    private byte[] pdf(Account actor, Key key) {
        synchronized (documents) {
            byte[] cached = documents.get(key);
            if (cached != null) return cached;
        }
        var file = materials.file(actor, key.course(), key.material(), key.version());
        byte[] pdf = PdfFirstPages.supports(file.filename()) ? file.bytes()
                : converter.convert(file, OfficeFormat.of(file.filename()));
        synchronized (documents) {
            byte[] previous = documents.put(key, pdf);
            cachedBytes += pdf.length - (previous == null ? 0 : previous.length);
            while (cachedBytes > MAX_CACHE_BYTES || documents.size() > MAX_CACHED_DOCUMENTS) {
                var oldest = documents.entrySet().iterator();
                cachedBytes -= oldest.next().getValue().length;
                oldest.remove();
            }
        }
        return pdf;
    }
}
