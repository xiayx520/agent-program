package com.xia.agentprogram.tools;

import org.springframework.ai.tool.annotation.Tool;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 时间工具类，提供当前日期和时间信息
 */
public class TimeTool {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss EEEE XXX", Locale.CHINA);

    @Tool(description = "Get the current date and time of the system")
    public String getCurrentDateTime() {
        ZonedDateTime now = ZonedDateTime.now();
        return "当前日期时间：" + now.format(FORMATTER) + "（时区：" + now.getZone().getId() + "）";
    }
}
