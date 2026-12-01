package com.xia.agentprogram.tools;

import cn.hutool.core.io.FileUtil;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.font.PdfFontFactory;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfWriter;
import com.itextpdf.layout.Document;
import com.itextpdf.layout.element.Paragraph;

import com.xia.agentprogram.constant.FileConstant;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

public class PDFGenerationTool {

    /**
     * 回退字体候选：优先系统自带 CJK 字体，均为 TrueType/AAT，可嵌入且覆盖中文、英文、常见符号。
     */
    private static final String[] FALLBACK_FONTS = {
            "C:/Windows/Fonts/msyh.ttc,0",      // 微软雅黑
            "C:/Windows/Fonts/simsun.ttc,0",    // 宋体
            "C:/Windows/Fonts/simhei.ttf",      // 黑体
            "/System/Library/Fonts/PingFang.ttc,0", // macOS 苹方
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc,0" // Linux Noto
    };

    /**
     * 缓存字体，避免每次调用都重新解析，也避免并发创建时互相干扰。
     */
    private static volatile PdfFont cachedFont;

    @Tool(description = "Generate a PDF file with given content")
    public String generatePDF(
            @ToolParam(description = "Name of the file to save the generated PDF") String fileName,
            @ToolParam(description = "Content to be included in the PDF") String content) {
        String fileDir = FileConstant.FILE_SAVE_DIR + "/pdf";
        // 防止 fileName 带路径分隔符造成目录穿越或写到别处
        String safeName = Paths.get(fileName).getFileName().toString();
        Path finalPath = Paths.get(fileDir, safeName);
        Path tempPath = finalPath.resolveSibling(safeName + ".tmp");
        try {
            FileUtil.mkdir(finalPath.getParent().toString());
            PdfFont font = resolveFont();
            try (PdfWriter writer = new PdfWriter(tempPath.toFile());
                 PdfDocument pdf = new PdfDocument(writer);
                 Document document = new Document(pdf)) {
                document.setFont(font);
                document.add(new Paragraph(content));
            }
            // 先写临时文件再原子替换，避免写入中途失败留下损坏的 PDF
            Files.move(tempPath, finalPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return "PDF generated successfully to: " + finalPath;
        } catch (IOException | RuntimeException e) {
            // 写入失败时清理临时文件
            FileUtil.del(tempPath.toFile());
            return "Error generating PDF: " + e.getMessage();
        }
    }

    /**
     * 按优先级解析可用字体：STSongStd-Light（font-asian）-> 系统 CJK 字体。
     * 都不可用时抛出异常，由调用方返回错误信息。
     */
    private static PdfFont resolveFont() throws IOException {
        PdfFont font = cachedFont;
        if (font != null) {
            return font;
        }
        synchronized (PDFGenerationTool.class) {
            if (cachedFont == null) {
                List<String> errors = new ArrayList<>();
                try {
                    cachedFont = PdfFontFactory.createFont("STSongStd-Light", "UniGB-UCS2-H",
                            PdfFontFactory.EmbeddingStrategy.PREFER_EMBEDDED);
                    return cachedFont;
                } catch (Exception e) {
                    errors.add("STSongStd-Light: " + e.getMessage());
                }
                for (String fontPath : FALLBACK_FONTS) {
                    if (!FileUtil.exist(fontPath.split(",")[0])) {
                        continue;
                    }
                    try {
                        cachedFont = PdfFontFactory.createFont(fontPath,
                                PdfFontFactory.EmbeddingStrategy.FORCE_EMBEDDED);
                        return cachedFont;
                    } catch (Exception e) {
                        errors.add(fontPath + ": " + e.getMessage());
                    }
                }
                throw new IOException("No usable CJK font found. Tried: " + String.join("; ", errors));
            }
            return cachedFont;
        }
    }
}
