package com.xia.agentprogram.tools;

import lombok.extern.slf4j.Slf4j;
import org.jsoup.HttpStatusException;
import org.jsoup.Jsoup;
import org.jsoup.UnsupportedMimeTypeException;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.IOException;
import java.time.Duration;
import java.util.regex.Pattern;

@Slf4j
public class WebScrapingTool {

    /**
     * 请求超时时间（毫秒），避免长时间阻塞 Agent 调用
     */
    private static final int TIMEOUT_MILLIS = 15000;

    /**
     * 最大响应体大小（默认 1MB 会直接报错，部分页面含大量内联资源会超限）
     */
    private static final int MAX_BODY_SIZE = 3 * 1024 * 1024;

    /**
     * 返回给模型的最大文本长度，防止超大页面撑爆上下文窗口
     */
    private static final int MAX_TEXT_LENGTH = 8000;

    /**
     * 完整浏览器 User-Agent，模拟真实浏览器避免被反爬拦截
     */
    private static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /**
     * 降级用 User-Agent，部分站点对完整浏览器 UA 校验更严格
     */
    private static final String FALLBACK_UA = "Mozilla/5.0 (compatible; WebContentReader/1.0)";

    /**
     * 判断 URL 是否已带协议头（http:// 或 https://）
     */
    private static final Pattern SCHEME_PATTERN = Pattern.compile("^(?i)https?://.*");

    /**
     * jsoup 提取到的正文低于该长度时，认为页面内容主要由 JavaScript 渲染，降级用无头浏览器抓取。
     * jsoup 不执行 JS，对 React/Vue 等 SPA 页面只能拿到空的 HTML 骨架。
     */
    private static final int MIN_BODY_TEXT_LENGTH = 300;

    /**
     * 无头浏览器等待页面 document.readyState 变为 complete 的超时时间（秒）
     */
    private static final long PAGE_LOAD_WAIT_SECONDS = 15;

    /**
     * readyState 完成后额外等待的毫秒数，给异步请求（AJAX 渲染）留出渲染时间
     */
    private static final long JS_RENDER_WAIT_MILLIS = 800;

    /**
     * 提取结果：格式化后的文本 + 正文长度（用于判断是否需要浏览器渲染）
     */
    private record ExtractedContent(String formatted, int bodyTextLength) {
    }

    @Tool(description = "Scrape and extract the readable text content from a web page. Returns the page title, description and main body text.")
    public String scrapeWebsite(@ToolParam(description = "URL of the web page to scrape, e.g. https://example.com/article") String url) {
        // 1. 预处理 URL：补全协议、限制仅支持 http/https，防止非法输入直接抛未受检异常
        String normalizedUrl = normalizeUrl(url);
        if (normalizedUrl == null) {
            return "Error: 无效的 URL，请提供以 http:// 或 https:// 开头的完整网址。";
        }

        // 2. 先用完整浏览器头请求，被拒（403/429 等）后降级重试一次
        try {
            ExtractedContent extracted = fetchAndExtract(normalizedUrl, BROWSER_UA);
            return maybeFallbackToBrowser(normalizedUrl, extracted);
        } catch (HttpStatusException e) {
            int status = e.getStatusCode();
            log.warn("抓取网页被服务器拒绝, status: {}, url: {}", status, normalizedUrl);
            // 403/429 常见原因是反爬校验 UA/Referer，换一个 UA 再试一次
            if (status == 403 || status == 429) {
                try {
                    ExtractedContent extracted = fetchAndExtract(normalizedUrl, FALLBACK_UA);
                    return maybeFallbackToBrowser(normalizedUrl, extracted);
                } catch (Exception retryEx) {
                    log.warn("降级重试仍失败, url: {}", normalizedUrl, retryEx);
                    return "无法抓取该网页（HTTP " + status + "）：该网站启用了严格的反爬虫机制或要求登录，建议改用搜索工具获取相关信息。";
                }
            }
            return "Error scraping web page: HTTP " + status + "，网页可能不存在或已被移除。";
        } catch (UnsupportedMimeTypeException e) {
            // PDF、图片、JSON 等非 HTML 内容，直接告诉模型该工具处理不了
            log.warn("目标不是可解析的 HTML 页面, mime: {}, url: {}", e.getMimeType(), normalizedUrl);
            return "无法抓取该网页：目标地址不是 HTML 页面（内容类型为 " + e.getMimeType() + "）。";
        } catch (IllegalArgumentException e) {
            // Jsoup 对格式非法的 URL 抛出 IllegalArgumentException（未受检异常），需显式捕获
            log.warn("URL 格式非法, url: {}", normalizedUrl);
            return "Error: 无效的 URL，无法解析该网址。";
        } catch (IOException e) {
            log.error("抓取网页内容失败, url: {}", normalizedUrl, e);
            return "Error scraping web page: " + e.getMessage();
        }
    }

    /**
     * 请求网页并提取正文文本
     */
    private ExtractedContent fetchAndExtract(String url, String userAgent) throws IOException {
        Document doc = Jsoup.connect(url)
                .timeout(TIMEOUT_MILLIS)
                .maxBodySize(MAX_BODY_SIZE)
                .userAgent(userAgent)
                .referrer("https://www.google.com/")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .followRedirects(true)
                .ignoreContentType(false)
                .get();

        return extractReadableText(doc);
    }

    /**
     * jsoup 抓取后判断正文是否过短：过短说明页面内容由 JavaScript 渲染，
     * 改用无头浏览器等待页面加载完成后重新抓取；浏览器也失败时回退返回 jsoup 结果。
     */
    private String maybeFallbackToBrowser(String url, ExtractedContent extracted) {
        if (extracted.bodyTextLength() < MIN_BODY_TEXT_LENGTH) {
            log.info("正文过短({} 字符)，尝试用无头浏览器渲染页面: {}", extracted.bodyTextLength(), url);
            String rendered = fetchWithBrowser(url);
            if (rendered != null) {
                return rendered;
            }
        }
        return extracted.formatted();
    }

    /**
     * 使用无头 Chrome 渲染页面：等待 document.readyState 变为 complete，
     * 再短暂等待异步渲染，最后解析渲染后的 DOM 提取正文。
     * 依赖本机已安装 Chrome（Selenium Manager 会自动下载对应版本的 chromedriver）。
     *
     * @return 提取的正文；失败返回 null（由调用方回退到 jsoup 结果）
     */
    private String fetchWithBrowser(String url) {
        ChromeDriver driver = null;
        try {
            ChromeOptions options = new ChromeOptions();
            options.addArguments(
                    "--headless=new",
                    "--disable-gpu",
                    "--no-sandbox",
                    "--disable-dev-shm-usage",
                    "--window-size=1280,800",
                    // 不加载图片，加快页面加载
                    "--blink-settings=imagesEnabled=false",
                    // 忽略部分自签名证书站点的 SSL 错误
                    "--ignore-certificate-errors"
            );
            options.setPageLoadTimeout(Duration.ofMillis(TIMEOUT_MILLIS));
            driver = new ChromeDriver(options);

            driver.get(url);

            // 等待页面加载完成（readyState == complete）
            new WebDriverWait(driver, Duration.ofSeconds(PAGE_LOAD_WAIT_SECONDS))
                    .until(d -> "complete".equals(((JavascriptExecutor) d).executeScript("return document.readyState")));

            // 再等一小段时间，给 SPA 的异步数据渲染留出时间
            Thread.sleep(JS_RENDER_WAIT_MILLIS);

            Document doc = Jsoup.parse(driver.getPageSource(), url);
            return extractReadableText(doc).formatted();
        } catch (Exception e) {
            log.warn("无头浏览器渲染失败, url: {}", url, e);
            return null;
        } finally {
            if (driver != null) {
                try {
                    driver.quit();
                } catch (Exception ignore) {
                    // 会话可能已失效，忽略 quit 异常
                }
            }
        }
    }

    /**
     * 从 Document 中提取标题、描述和正文文本，而不是返回原始 HTML。
     * 原始 HTML 截断后只会得到无意义的标签头，模型无法从中获取有效信息。
     */
    private ExtractedContent extractReadableText(Document doc) {
        doc.select("script, style, noscript, iframe, nav, header, footer, aside, svg, form").remove();

        StringBuilder sb = new StringBuilder();

        String title = doc.title();
        if (title != null && !title.isBlank()) {
            sb.append("标题: ").append(title.trim()).append("\n");
        }

        // meta description 往往是页面摘要，对模型很有价值
        Element metaDesc = doc.selectFirst("meta[name=description]");
        if (metaDesc != null) {
            String content = metaDesc.attr("content");
            if (!content.isBlank()) {
                sb.append("描述: ").append(content.trim()).append("\n");
            }
        }

        // 正文提取：优先语义化标签（article/main），否则回退到 body
        Element contentRoot = doc.selectFirst("article");
        if (contentRoot == null) {
            contentRoot = doc.selectFirst("main");
        }
        if (contentRoot == null) {
            contentRoot = doc.body();
        }

        String text = contentRoot != null ? contentRoot.text() : "";
        // 将连续空白压成单个空格，去掉行内元素拼接产生的大量空白
        text = text.replaceAll("\\s+", " ").trim();

        if (text.isEmpty()) {
            String msg = sb.length() > 0 ? sb.toString().trim() : "网页抓取成功，但未提取到正文文本内容。";
            return new ExtractedContent(msg, 0);
        }

        if (sb.length() > 0) {
            sb.append("\n正文:\n");
        }
        sb.append(text);

        String result = sb.toString();
        // 超长文本截断，只保留前 MAX_TEXT_LENGTH 个字符，并提示模型内容被截断
        if (result.length() > MAX_TEXT_LENGTH) {
            result = result.substring(0, MAX_TEXT_LENGTH) + "\n\n[内容过长，已截断]";
        }
        return new ExtractedContent(result, text.length());
    }

    /**
     * URL 预处理：
     * 1. 去除首尾空白
     * 2. 缺少协议时默认补 https://（用户常输入 www.example.com）
     * 3. 仅允许 http/https 协议，拒绝 file:// 等有安全风险的协议
     */
    private String normalizeUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = url.trim();
        if (!SCHEME_PATTERN.matcher(trimmed).matches()) {
            // 形如 example.com 或 www.example.com，补全协议
            if (trimmed.matches("^[\\w-]+(\\.[\\w-]+)+.*") && !trimmed.contains("://")) {
                trimmed = "https://" + trimmed;
            } else {
                return null;
            }
        }
        // 限制协议，防止 file:、data: 等协议读取本地资源
        if (!trimmed.matches("^(?i)https?://.*")) {
            return null;
        }
        return trimmed;
    }
}
