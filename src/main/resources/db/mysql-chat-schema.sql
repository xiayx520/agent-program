-- MySQL 聊天记忆存储建库建表脚本
-- 说明：MysqlChatMemory 在应用启动时会自动执行等价的建库建表逻辑，
--       本脚本用于手动初始化或查看表结构。

CREATE DATABASE IF NOT EXISTS `agent_chat`
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE `agent_chat`;

CREATE TABLE IF NOT EXISTS `chat_messages` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `conversation_id` VARCHAR(255) NOT NULL COMMENT '会话ID',
    `message_type`    VARCHAR(20)  NOT NULL COMMENT '消息类型 USER/ASSISTANT/SYSTEM/TOOL',
    `content`         MEDIUMTEXT   COMMENT '消息文本（TOOL 消息为 ToolResponse JSON 数组）',
    `metadata`        TEXT         COMMENT '消息元数据 JSON',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_chat_conv` (`conversation_id`),
    KEY `idx_chat_conv_time` (`conversation_id`, `created_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci
  COMMENT = 'AI 聊天消息记录';
