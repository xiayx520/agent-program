package com.xia.agentprogram.tools;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpUtil;
import com.xia.agentprogram.constant.FileConstant;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.File;
import java.io.IOException;
import java.net.URI;

public class ResourceDownloadTool {

    private static final String FILE_DIR = FileConstant.FILE_SAVE_DIR + "/download";

    /** Download timeout in milliseconds. */
    private static final int DOWNLOAD_TIMEOUT_MS = 60_000;

    @Tool(description = "Download a resource from a given URL and save it to a file")
    public String downloadResource(@ToolParam(description = "URL of the resource to download") String url,
                                   @ToolParam(description = "Name of the file to save the downloaded resource") String fileName) {
        if (StrUtil.isBlank(url)) {
            return "Error downloading resource: url is blank";
        }
        if (!isValidHttpUrl(url)) {
            return "Error downloading resource: only http/https urls are supported: " + url;
        }
        File file = resolveFile(fileName);
        if (file == null) {
            return "Error downloading resource: illegal file name: " + fileName;
        }
        try {
            FileUtil.mkdir(FILE_DIR);
            HttpUtil.downloadFile(url, file, DOWNLOAD_TIMEOUT_MS);
            if (!file.exists() || file.length() == 0) {
                return "Error downloading resource: downloaded file is empty: " + fileName;
            }
            return "Resource downloaded successfully to: " + file.getPath()
                    + " (size: " + FileUtil.readableFileSize(file.length()) + ")";
        } catch (Exception e) {
            // Clean up partial file left by a failed download
            FileUtil.del(file);
            return "Error downloading resource: " + e.getMessage();
        }
    }

    /**
     * Check whether the URL is a valid http/https URL.
     */
    private boolean isValidHttpUrl(String url) {
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        } catch (IllegalArgumentException e) {
            return false;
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
