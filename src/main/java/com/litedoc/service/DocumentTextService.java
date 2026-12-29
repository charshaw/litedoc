package com.litedoc.service;

import com.litedoc.config.AppProperties;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class DocumentTextService {
    private static final Set<String> TEXT_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "txt", "lnk", "md", "markdown", "json", "xml", "yml", "yaml", "csv", "tsv", "log", "ini", "conf",
            "html", "htm", "css", "scss", "js", "mjs", "cjs", "ts", "vue", "jsx", "tsx", "java", "kt",
            "py", "go", "rs", "c", "h", "cpp", "hpp", "cs", "php", "rb", "sql", "properties", "toml"
    ));
    private static final Set<String> IMAGE_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico"
    ));
    private static final Set<String> AUDIO_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "mp3", "wav", "ogg", "m4a", "flac"
    ));
    private static final Set<String> VIDEO_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "mp4", "webm", "ogv"
    ));

    private final AppProperties properties;

    public DocumentTextService(AppProperties properties) {
        this.properties = properties;
    }

    public String mimeType(String fileName, String extension) {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        if ("md".equals(ext) || "markdown".equals(ext)) return "text/markdown";
        if ("txt".equals(ext) || "log".equals(ext) || "csv".equals(ext) || "tsv".equals(ext)) return "text/plain";
        if ("lnk".equals(ext)) return "text/plain";
        if ("json".equals(ext)) return "application/json";
        if ("xml".equals(ext)) return "application/xml";
        if ("html".equals(ext) || "htm".equals(ext)) return "text/html";
        if ("css".equals(ext)) return "text/css";
        if ("js".equals(ext) || "mjs".equals(ext)) return "text/javascript";
        if ("pdf".equals(ext)) return "application/pdf";
        if ("png".equals(ext)) return "image/png";
        if ("jpg".equals(ext) || "jpeg".equals(ext)) return "image/jpeg";
        if ("gif".equals(ext)) return "image/gif";
        if ("webp".equals(ext)) return "image/webp";
        if ("svg".equals(ext)) return "image/svg+xml";
        if ("mp3".equals(ext)) return "audio/mpeg";
        if ("wav".equals(ext)) return "audio/wav";
        if ("ogg".equals(ext)) return "audio/ogg";
        if ("mp4".equals(ext)) return "video/mp4";
        if ("webm".equals(ext)) return "video/webm";
        if ("doc".equals(ext)) return "application/msword";
        if ("docx".equals(ext)) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if ("xls".equals(ext)) return "application/vnd.ms-excel";
        if ("xlsx".equals(ext)) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if ("ppt".equals(ext)) return "application/vnd.ms-powerpoint";
        if ("pptx".equals(ext)) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if ("zip".equals(ext)) return "application/zip";
        if ("rar".equals(ext)) return "application/vnd.rar";
        if ("7z".equals(ext)) return "application/x-7z-compressed";
        return "application/octet-stream";
    }

    public boolean isText(String extension) {
        return TEXT_EXTENSIONS.contains(extension == null ? "" : extension.toLowerCase(Locale.ROOT));
    }

    public String extractText(String extension, byte[] bytes) {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        try {
            if (isText(ext)) {
                return limit(decodeText(bytes));
            }
            if ("pdf".equals(ext)) {
                try (PDDocument doc = PDDocument.load(bytes)) {
                    return limit(new PDFTextStripper().getText(doc));
                }
            }
            if ("docx".equals(ext)) {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
                    StringBuilder sb = new StringBuilder();
                    for (IBodyElement element : doc.getBodyElements()) {
                        if (element instanceof XWPFParagraph) {
                            appendLine(sb, ((XWPFParagraph) element).getText());
                        } else if (element instanceof XWPFTable) {
                            for (XWPFTableRow row : ((XWPFTable) element).getRows()) {
                                row.getTableCells().forEach(cell -> sb.append(cell.getText()).append('\t'));
                                sb.append('\n');
                            }
                        }
                    }
                    return limit(sb.toString());
                }
            }
            if ("xlsx".equals(ext) || "xls".equals(ext)) {
                try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                    DataFormatter formatter = new DataFormatter();
                    StringBuilder sb = new StringBuilder();
                    for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                        Sheet sheet = workbook.getSheetAt(s);
                        sb.append("## ").append(sheet.getSheetName()).append('\n');
                        int maxRow = Math.min(sheet.getLastRowNum(), 300);
                        for (int r = sheet.getFirstRowNum(); r <= maxRow; r++) {
                            Row row = sheet.getRow(r);
                            if (row == null) continue;
                            int maxCol = Math.min(row.getLastCellNum(), 50);
                            for (int c = 0; c < maxCol; c++) {
                                Cell cell = row.getCell(c);
                                if (cell != null) sb.append(formatter.formatCellValue(cell));
                                if (c + 1 < maxCol) sb.append('\t');
                            }
                            sb.append('\n');
                        }
                    }
                    return limit(sb.toString());
                }
            }
            if ("pptx".equals(ext)) {
                try (XMLSlideShow show = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
                    StringBuilder sb = new StringBuilder();
                    int slideNo = 1;
                    for (XSLFSlide slide : show.getSlides()) {
                        sb.append("## 幻灯片 ").append(slideNo++).append('\n');
                        for (XSLFShape shape : slide.getShapes()) {
                            if (shape instanceof XSLFTextShape) appendLine(sb, ((XSLFTextShape) shape).getText());
                        }
                    }
                    return limit(sb.toString());
                }
            }
            if ("doc".equals(ext)) {
                try (HWPFDocument doc = new HWPFDocument(new ByteArrayInputStream(bytes))) {
                    return limit(doc.getDocumentText());
                }
            }
            if ("ppt".equals(ext)) {
                try (HSLFSlideShow show = new HSLFSlideShow(new ByteArrayInputStream(bytes))) {
                    StringBuilder sb = new StringBuilder();
                    show.getSlides().forEach(slide -> sb.append(slide.getTitle()).append('\n'));
                    return limit(sb.toString());
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public Map<String, Object> preview(String extension, byte[] bytes) {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        if (isText(ext)) {
            String text = limit(decodeText(bytes));
            if ("md".equals(ext) || "markdown".equals(ext)) {
                result.put("kind", "markdown");
            } else if ("csv".equals(ext) || "tsv".equals(ext)) {
                result.put("kind", "csv");
                result.put("delimiter", "tsv".equals(ext) ? "\t" : ",");
            } else {
                result.put("kind", "text");
                result.put("language", ext);
            }
            result.put("text", text);
            return result;
        }
        if (IMAGE_EXTENSIONS.contains(ext) || "svg".equals(ext)) {
            result.put("kind", "image");
            return result;
        }
        if (AUDIO_EXTENSIONS.contains(ext)) {
            result.put("kind", "audio");
            return result;
        }
        if (VIDEO_EXTENSIONS.contains(ext)) {
            result.put("kind", "video");
            return result;
        }
        if ("pdf".equals(ext)) {
            result.put("kind", "pdf");
            return result;
        }
        try {
            if ("docx".equals(ext)) {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
                    List<Map<String, Object>> blocks = new ArrayList<Map<String, Object>>();
                    for (IBodyElement element : doc.getBodyElements()) {
                        if (element instanceof XWPFParagraph) {
                            XWPFParagraph p = (XWPFParagraph) element;
                            if (p.getText() == null || p.getText().trim().isEmpty()) continue;
                            Map<String, Object> block = new LinkedHashMap<String, Object>();
                            String style = p.getStyle() == null ? "" : p.getStyle().toLowerCase(Locale.ROOT);
                            block.put("type", style.contains("heading") || style.contains("标题") ? "heading" : "paragraph");
                            block.put("text", p.getText());
                            blocks.add(block);
                        } else if (element instanceof XWPFTable) {
                            List<List<String>> rows = new ArrayList<List<String>>();
                            for (XWPFTableRow row : ((XWPFTable) element).getRows()) {
                                List<String> cells = new ArrayList<String>();
                                row.getTableCells().forEach(cell -> cells.add(cell.getText()));
                                rows.add(cells);
                            }
                            Map<String, Object> block = new LinkedHashMap<String, Object>();
                            block.put("type", "table");
                            block.put("rows", rows);
                            blocks.add(block);
                        }
                    }
                    result.put("kind", "docx");
                    result.put("blocks", blocks);
                    return result;
                }
            }
            if ("xlsx".equals(ext)) {
                try (XSSFPreviewHelper ignored = new XSSFPreviewHelper()) {
                    Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes));
                    try {
                        DataFormatter formatter = new DataFormatter();
                        List<Map<String, Object>> sheets = new ArrayList<Map<String, Object>>();
                        for (int s = 0; s < Math.min(workbook.getNumberOfSheets(), 8); s++) {
                            Sheet sheet = workbook.getSheetAt(s);
                            List<List<String>> rows = new ArrayList<List<String>>();
                            int maxRow = Math.min(sheet.getLastRowNum(), 250);
                            for (int r = sheet.getFirstRowNum(); r <= maxRow; r++) {
                                Row row = sheet.getRow(r);
                                List<String> values = new ArrayList<String>();
                                int maxCol = row == null ? 0 : Math.min(row.getLastCellNum(), 30);
                                for (int c = 0; c < maxCol; c++) {
                                    Cell cell = row.getCell(c);
                                    values.add(cell == null ? "" : formatter.formatCellValue(cell));
                                }
                                rows.add(values);
                            }
                            Map<String, Object> item = new LinkedHashMap<String, Object>();
                            item.put("name", sheet.getSheetName());
                            item.put("rows", rows);
                            sheets.add(item);
                        }
                        result.put("kind", "xlsx");
                        result.put("sheets", sheets);
                        return result;
                    } finally {
                        workbook.close();
                    }
                }
            }
            if ("pptx".equals(ext)) {
                try (XMLSlideShow show = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
                    List<Map<String, Object>> slides = new ArrayList<Map<String, Object>>();
                    int no = 1;
                    for (XSLFSlide slide : show.getSlides()) {
                        List<String> texts = new ArrayList<String>();
                        for (XSLFShape shape : slide.getShapes()) {
                            if (shape instanceof XSLFTextShape) {
                                String text = ((XSLFTextShape) shape).getText();
                                if (text != null && !text.trim().isEmpty()) texts.add(text);
                            }
                        }
                        Map<String, Object> item = new LinkedHashMap<String, Object>();
                        item.put("number", no++);
                        item.put("texts", texts);
                        slides.add(item);
                    }
                    result.put("kind", "pptx");
                    result.put("slides", slides);
                    return result;
                }
            }
        } catch (Throwable ignored) {
        }
        String extracted = extractText(ext, bytes);
        if (!extracted.isEmpty()) {
            result.put("kind", "text");
            result.put("text", extracted);
        } else {
            result.put("kind", "unsupported");
        }
        return result;
    }

    private String decodeText(byte[] bytes) {
        int sample = Math.min(bytes.length, 65536);
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, sample));
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (CharacterCodingException ex) {
            try {
                return new String(bytes, Charset.forName("GB18030"));
            } catch (Exception ignored) {
                return new String(bytes, StandardCharsets.UTF_8);
            }
        }
    }

    private void appendLine(StringBuilder sb, String text) {
        if (text != null && !text.trim().isEmpty()) {
            sb.append(text.trim()).append('\n');
        }
    }

    private String limit(String value) {
        if (value == null) return "";
        String cleaned = value.replace("\u0000", "");
        int max = properties.getExtractedTextLimit();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    private static final class XSSFPreviewHelper implements AutoCloseable {
        @Override
        public void close() {
        }
    }
}
