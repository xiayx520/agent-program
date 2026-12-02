package com.xia.agentprogram.tools;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSender;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class EmailToolTest {

    @Resource
    private JavaMailSender javaMailSender;

    @Value("${spring.mail.username}")
    private String mailUsername;

    @Test
    void sendEmail() {
        EmailTool emailTool = new EmailTool(javaMailSender, mailUsername);
        String result = emailTool.sendEmail("xxxxxx@qq.com", "Test Subject", "Test Content");
        System.out.println(result);
    }
}