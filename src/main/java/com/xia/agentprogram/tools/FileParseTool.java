package com.xia.agentprogram.tools;

import cn.hutool.core.util.StrUtil;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;
import com.itextpdf.kernel.pdf.canvas.parser.listener.LocationTextExtractionStrategy;
import com.xia.agentprogram.constant.FileConstant;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 文件解析工具类，提取 Word、Excel、CSV、PDF 文件中的文本内容
 */
public class FileParseTool {

    private static final List<String> SEARCH_SUBDIRS = List.of("file", "download", "pdf");

    @Tool(description = "Parse and extract text content from a Word (.doc/.docx), Excel (.xls/.xlsx), CSV (.csv), or PDF file")
    public String parseFile(
            @ToolParam(description = "Name of the file to parse under the tmp directory; file/download/pdf subdirectories are also searched") String fileName) {
        File file = resolveFile(fileName);
        if (file == null) {
            return "文件解析失败：找不到文件或文件名非法：" + fileName;
        }

        String name = file.getName().toLowerCase(Locale.ROOT);
        try {
            String content;
            if (name.endsWith(".docx")) {
                content = parseDocx(file);
            } else if (name.endsWith(".doc")) {
                content = parseDoc(file);
            } else if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
                content = parseExcel(file);
            } else if (name.endsWith(".csv")) {
                content = parseCsv(file);
            } else if (name.endsWith(".pdf")) {
                content = parsePdf(file);
            } else {
                return "文件解析失败：不支持的文件类型：" + file.getName();
            }

            if (StrUtil.isBlank(content)) {
                return "文件解析成功，但未提取到文本内容：" + file.getName();
            }
            return "文件解析成功：" + file.getName() + "\n" + content;
        } catch (Exception e) {
            return "文件解析失败：" + e.getMessage();
        }
    }

    private String parseDocx(File file) throws IOException {
        try (InputStream in = Files.newInputStream(file.toPath());
             XWPFDocument document = new XWPFDocument(in);
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            return extractor.getText();
        }
    }

    private String parseDoc(File file) throws IOException {
        try (InputStream in = Files.newInputStream(file.toPath());
             HWPFDocument document = new HWPFDocument(in);
             WordExtractor extractor = new WordExtractor(document)) {
            return extractor.getText();
        }
    }

    private String parseExcel(File file) throws IOException {
        DataFormatter formatter = new DataFormatter(Locale.CHINA);
        try (InputStream in = Files.newInputStream(file.toPath());
             Workbook workbook = WorkbookFactory.create(in)) {
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                Sheet sheet = workbook.getSheetAt(i);
                result.append("Sheet: ").append(sheet.getSheetName()).append('\n');
                for (Row row : sheet) {
                    StringBuilder rowText = new StringBuilder();
                    for (Cell cell : row) {
                        String value = formatter.formatCellValue(cell, evaluator);
                        if (!value.isBlank()) {
                            if (rowText.length() > 0) {
                                rowText.append('\t');
                            }
                            rowText.append(value);
                        }
                    }
                    if (!rowText.isEmpty()) {
                        result.append(rowText).append('\n');
                    }
                }
            }
            return result.toString();
        }
    }

    private String parseCsv(File file) throws IOException {
        String text = decodeCsv(Files.readAllBytes(file.toPath()));
        StringBuilder result = new StringBuilder();
        for (List<String> row : parseCsvRows(text)) {
            if (row.stream().allMatch(String::isBlank)) {
                continue;
            }
            result.append(String.join("\t", row)).append('\n');
        }
        return result.toString();
    }

    private String decodeCsv(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (CharacterCodingException e) {
            return new String(bytes, Charset.forName("GBK"));
        }
    }

    private List<List<String>> parseCsvRows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
                continue;
            }

            if (c == '"' && field.length() == 0) {
                inQuotes = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                row.add(field.toString());
                rows.add(row);
                row = new ArrayList<>();
                field.setLength(0);
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
            } else {
                field.append(c);
            }
        }

        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    private String parsePdf(File file) throws IOException {
        try (PdfDocument document = new PdfDocument(new PdfReader(file))) {
            StringBuilder result = new StringBuilder();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                String pageText = PdfTextExtractor.getTextFromPage(
                        document.getPage(page), new LocationTextExtractionStrategy());
                if (pageText != null && !pageText.isBlank()) {
                    if (result.length() > 0) {
                        result.append('\n');
                    }
                    result.append(pageText.stripTrailing());
                }
            }
            return result.toString();
        }
    }

    /**
     * 在 tmp 根目录及其 file/download/pdf 子目录中查找文件，并限制路径不能逃出 tmp 目录。
     */
    private File resolveFile(String fileName) {
        if (StrUtil.isBlank(fileName)) {
            return null;
        }
        try {
            File root = new File(FileConstant.FILE_SAVE_DIR);
            String canonicalRoot = root.getCanonicalPath();

            List<File> candidates = new java.util.ArrayList<>();
            candidates.add(new File(root, fileName));
            SEARCH_SUBDIRS.forEach(subdir -> candidates.add(new File(new File(root, subdir), fileName)));

            for (File candidate : candidates) {
                String canonicalPath = candidate.getCanonicalPath();
                if (!canonicalPath.startsWith(canonicalRoot + File.separator)) {
                    continue;
                }
                if (candidate.isFile()) {
                    return new File(canonicalPath);
                }
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }
}
