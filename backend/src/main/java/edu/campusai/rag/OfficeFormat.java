package edu.campusai.rag;

import java.util.Locale;

enum OfficeFormat {
    DOCX(".docx", "Office Open XML Text", "writer_pdf_Export"),
    PPT(".ppt", "MS PowerPoint 97", "impress_pdf_Export"),
    PPTX(".pptx", "Impress MS PowerPoint 2007 XML", "impress_pdf_Export");

    private final String extension;
    private final String inputFilter;
    private final String pdfFilter;

    OfficeFormat(String extension, String inputFilter, String pdfFilter) {
        this.extension = extension;
        this.inputFilter = inputFilter;
        this.pdfFilter = pdfFilter;
    }

    static OfficeFormat of(String filename) {
        String normalized = filename.toLowerCase(Locale.ROOT);
        for (OfficeFormat format : values()) {
            if (normalized.endsWith(format.extension)) return format;
        }
        throw new RagException(400, "原版式预览仅支持 DOCX、PPT 和 PPTX 文件");
    }

    String sourceName() { return "source" + extension; }

    String importOption() { return "--infilter=" + inputFilter; }

    String exportFilter() { return "pdf:" + pdfFilter; }

    String pdfName(String filename) {
        String stem = filename.substring(0, filename.length() - extension.length());
        return (stem.isBlank() ? "资料" : stem) + ".pdf";
    }
}
