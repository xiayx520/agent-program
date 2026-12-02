package com.xia.agentprogram.tools;

import jakarta.mail.internet.InternetAddress;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.nio.charset.StandardCharsets;

/**
 * 邮件工具类，通过 SMTP 向用户发送邮件
 */
public class EmailTool {

    private final JavaMailSender mailSender;
    private final String fromAddress;

    public EmailTool(JavaMailSender mailSender, String fromAddress) {
        this.mailSender = mailSender;
        this.fromAddress = fromAddress;
    }

    @Tool(description = "Send an email to one or more recipients")
    public String sendEmail(
            @ToolParam(description = "Recipient email address(es), separated by commas") String to,
            @ToolParam(description = "Email subject") String subject,
            @ToolParam(description = "Plain text email content") String content) {
        if (mailSender == null) {
            return "发送邮件失败：邮件服务未配置";
        }
        if (fromAddress == null || fromAddress.isBlank()) {
            return "发送邮件失败：未配置发件邮箱，请设置环境变量 MAIL_USERNAME";
        }
        if (to == null || to.isBlank()) {
            return "发送邮件失败：收件人不能为空";
        }
        if (subject == null || subject.isBlank()) {
            return "发送邮件失败：邮件主题不能为空";
        }
        if (content == null || content.isBlank()) {
            return "发送邮件失败：邮件内容不能为空";
        }
        try {
            InternetAddress[] recipients = InternetAddress.parse(to, true);
            if (recipients.length == 0) {
                return "发送邮件失败：收件人邮箱格式不正确";
            }

            var message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(fromAddress));
            helper.setTo(recipients);
            helper.setSubject(subject);
            helper.setText(content);
            mailSender.send(message);
            return "邮件发送成功，收件人：" + to;
        } catch (Exception e) {
            return "发送邮件失败：" + e.getMessage();
        }
    }
}
