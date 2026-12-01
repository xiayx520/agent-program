package com.xia.agentprogram.tools;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.xia.agentprogram.constant.FileConstant;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.File;
import java.io.IOException;

public class FileOperationTool {

    private static final String FILE_DIR = FileConstant.FILE_SAVE_DIR + "/file";

    @Tool(description = "Read the content of a file")
    public String readFile(@ToolParam(description = "The name of the file to read") String fileName) {
        File file = resolveFile(fileName);
        if (file == null) {
            return "Error reading file: illegal file name: " + fileName;
        }
        if (!file.exists()) {
            return "Error reading file: file not found: " + fileName;
        }
        if (!file.isFile()) {
            return "Error reading file: not a regular file: " + fileName;
        }
        try {
            return FileUtil.readUtf8String(file);
        } catch (Exception e) {
            return "Error reading file: " + e.getMessage();
        }
    }

    @Tool(description = "Write content to a file")
    public String writeFile(@ToolParam(description = "The name of the file to write") String fileName,
                           @ToolParam(description = "The content to write to the file") String content) {
        File file = resolveFile(fileName);
        if (file == null) {
            return "Error writing file: illegal file name: " + fileName;
        }
        if (file.isDirectory()) {
            return "Error writing file: target is a directory: " + fileName;
        }
        try {
            FileUtil.mkdir(FILE_DIR);
            FileUtil.writeUtf8String(content, file);
            return "File written successfully to: " + fileName;
        } catch (Exception e) {
            return "Error writing file: " + e.getMessage();
        }
    }

    /**
     * Resolve the file path to prevent directory traversal attacks.
     *
     * @param fileName The name of the file.
     * @return The resolved file object, or null if the file name is invalid.
     */
    private File resolveFile(String fileName) {
        if (StrUtil.isBlank(fileName)) {
            return null;
        }
        try {
            File dir = new File(FILE_DIR);
            File file = new File(dir, fileName);
            String canonicalPath = file.getCanonicalPath();
            String canonicalDir = dir.getCanonicalPath() + File.separator;
            if (!canonicalPath.startsWith(canonicalDir)) {
                return null;
            }
            return new File(canonicalPath);
        } catch (IOException e) {
            return null;
        }
    }
}
