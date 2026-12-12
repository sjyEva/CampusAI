package edu.campusai.rag;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.Semaphore;

@Component
class PdfFirstPages {
    private static final Logger log = LoggerFactory.getLogger(PdfFirstPages.class);
    private static final int MAX_EDGE = 1280;
    private final Semaphore renders = new Semaphore(2);
    private final JdbcClient jdbc;

    PdfFirstPages(JdbcClient jdbc) { this.jdbc = jdbc; }

    static boolean supports(String filename) { return filename.toLowerCase(Locale.ROOT).endsWith(".pdf"); }

    // Optional derivative: rendering pressure and individual PDF failures must not block a material write.
    byte[] render(String filename, byte[] content) {
        if (!supports(filename) || !renders.tryAcquire()) return null;
        try (var document = Loader.loadPDF(content)) {
            int pages = document.getNumberOfPages();
            if (document.isEncrypted() || pages < 1 || pages > DocumentParser.MAX_PDF_PAGES) return null;
            return renderPage(document, 0);
        } catch (IOException | RuntimeException failure) {
            log.warn("Skipping PDF first-page image ({})", failure.getClass().getSimpleName());
            return null;
        } finally {
            renders.release();
        }
    }

    static byte[] renderPage(PDDocument document, int pageIndex) throws IOException {
        PDRectangle box = document.getPage(pageIndex).getCropBox();
        if (!Float.isFinite(box.getWidth()) || !Float.isFinite(box.getHeight())
                || box.getWidth() <= 0 || box.getHeight() <= 0) throw new IOException("Invalid PDF crop box");
        float scale = MAX_EDGE / Math.max(box.getWidth(), box.getHeight());
        if (!Float.isFinite(scale) || scale <= 0) throw new IOException("Invalid PDF page scale");
        var renderer = new PDFRenderer(document);
        renderer.setSubsamplingAllowed(true);
        BufferedImage page = renderer.renderImage(pageIndex, scale, ImageType.RGB);
        try {
            return jpeg(page);
        } finally {
            page.flush();
        }
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var bytes = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            var parameters = writer.getDefaultWriteParam();
            parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            parameters.setCompressionQuality(0.85f);
            writer.write(null, new IIOImage(image, null, null), parameters);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    boolean exists(String id, int version) {
        return jdbc.sql("SELECT 1 FROM rag_material_first_page WHERE material_id=? AND version=?")
                .params(id, version).query(Integer.class).optional().isPresent();
    }

    void insert(String id, int version, byte[] image) {
        if (image != null) {
            jdbc.sql("INSERT INTO rag_material_first_page(material_id,version,jpeg) VALUES (?,?,?)")
                    .params(id, version, image).update();
        }
    }

    // A previous backend may have changed the file without removing its older derivative.
    // The caller holds the parent row lock, so replacing the single row is atomic.
    void replace(String id, int version, byte[] image) {
        jdbc.sql("DELETE FROM rag_material_first_page WHERE material_id=?").param(id).update();
        insert(id, version, image);
    }

    record FirstPage(int version, Integer size, byte[] image) {}

    FirstPage find(long courseId, String id, int version, boolean student, boolean includeImage) {
        return jdbc.sql("""
                SELECT m.version, OCTET_LENGTH(p.jpeg) AS size_bytes,
                       CASE WHEN :includeImage THEN p.jpeg END AS image
                FROM rag_material m
                LEFT JOIN rag_material_first_page p ON p.material_id=m.id AND p.version=m.version AND p.version=:version
                WHERE m.id=:id AND m.course_id=:course
                  AND (:student=FALSE OR (m.published=TRUE AND m.parse_status='READY'))
                """).param("includeImage", includeImage).param("version", version)
                .param("id", id).param("course", courseId).param("student", student)
                .query((rs, rowNum) -> new FirstPage(rs.getInt("version"), rs.getObject("size_bytes", Integer.class),
                        rs.getBytes("image")))
                .optional().orElseThrow(() -> new RagException(404, "资料不存在或无访问权限"));
    }
}
