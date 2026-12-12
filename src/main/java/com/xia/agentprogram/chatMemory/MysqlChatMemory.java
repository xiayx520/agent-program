package com.xia.agentprogram.chatMemory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 基于 MySQL 的聊天记忆存储。
 *
 * <p>实现 {@link ChatMemory} 与 {@link ChatMemoryRepository} 两个接口，既可以直接作为
 * {@code MessageChatMemoryAdvisor} 的 memory 使用，也可以作为
 * {@code MessageWindowChatMemory.builder().chatMemoryRepository(...)} 的仓库使用。</p>
 *
 * <p>启动时自动创建数据库 {@code agent_chat} 与表 {@code chat_messages}，无需手动执行 SQL。</p>
 */
@Slf4j
@Component
public class MysqlChatMemory implements ChatMemory, ChatMemoryRepository {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TABLE_NAME = "chat_messages";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final HikariDataSource dataSource;

    public MysqlChatMemory(@Value("${mysql.chat.host:localhost}") String host,
                           @Value("${mysql.chat.port:3306}") int port,
                           @Value("${mysql.chat.database:agent_chat}") String database,
                           @Value("${mysql.chat.username:root}") String username,
                           @Value("${mysql.chat.password:123456}") String password) {

        String params = "useUnicode=true&characterEncoding=utf8&useSSL=false"
                + "&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        String serverUrl = "jdbc:mysql://" + host + ":" + port + "/?" + params;

        createDatabaseIfNotExists(serverUrl, database, username, password);

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://" + host + ":" + port + "/" + database + "?" + params);
        config.setUsername(username);
        config.setPassword(password);
        config.setDriverClassName("com.mysql.cj.jdbc.Driver");
        config.setPoolName("chat-memory-mysql-pool");
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(2);
        this.dataSource = new HikariDataSource(config);
        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        createTableIfNotExists();
        log.info("MysqlChatMemory 初始化完成: {}:{}/{}", host, port, database);
    }

    private void createDatabaseIfNotExists(String serverUrl, String database, String username, String password) {
        try (Connection conn = DriverManager.getConnection(serverUrl, username, password);
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("CREATE DATABASE IF NOT EXISTS `" + database
                    + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        } catch (Exception e) {
            log.error("创建 MySQL 数据库 {} 失败", database, e);
            throw new IllegalStateException("无法创建 MySQL 数据库 " + database, e);
        }
    }

    private void createTableIfNotExists() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS chat_messages (
                    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
                    conversation_id VARCHAR(255) NOT NULL COMMENT '会话ID',
                    message_type VARCHAR(20) NOT NULL COMMENT '消息类型 USER/ASSISTANT/SYSTEM/TOOL',
                    content MEDIUMTEXT COMMENT '消息文本（TOOL 消息为 ToolResponse JSON 数组）',
                    metadata TEXT COMMENT '消息元数据 JSON',
                    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    PRIMARY KEY (id),
                    KEY idx_chat_conv (conversation_id),
                    KEY idx_chat_conv_time (conversation_id, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 聊天消息记录'
                """);
    }

    // -------------------- ChatMemory --------------------

    @Override
    public void add(String conversationId, List<Message> messages) {
        insertMessages(conversationId, messages);
    }

    @Override
    public List<Message> get(String conversationId) {
        return findByConversationId(conversationId);
    }

    @Override
    public void clear(String conversationId) {
        deleteByConversationId(conversationId);
    }

    // -------------------- ChatMemoryRepository --------------------

    @Override
    public List<String> findConversationIds() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT conversation_id FROM " + TABLE_NAME + " ORDER BY conversation_id", String.class);
    }

    @Override
    public List<Message> findByConversationId(String conversationId) {
        return jdbcTemplate.query(
                "SELECT message_type, content, metadata FROM " + TABLE_NAME
                        + " WHERE conversation_id = ? ORDER BY id ASC",
                (rs, rowNum) -> toMessage(
                        rs.getString("message_type"),
                        rs.getString("content"),
                        rs.getString("metadata")),
                conversationId);
    }

    /**
     * Spring AI 的 ChatMemoryRepository.saveAll 语义是「替换该会话的全部消息」，
     * MessageWindowChatMemory.add 会先读出历史、合并截断后整体写回，因此这里必须先删后插。
     */
    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("DELETE FROM " + TABLE_NAME + " WHERE conversation_id = ?", conversationId);
            insertMessages(conversationId, messages);
        });
    }

    private void insertMessages(String conversationId, List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        List<Object[]> batch = new ArrayList<>(messages.size());
        for (Message message : messages) {
            batch.add(new Object[]{
                    conversationId,
                    message.getMessageType().name(),
                    extractContent(message),
                    serializeMetadata(message)
            });
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO " + TABLE_NAME
                        + " (conversation_id, message_type, content, metadata) VALUES (?, ?, ?, ?)",
                batch);
    }

    @Override
    public void deleteByConversationId(String conversationId) {
        jdbcTemplate.update("DELETE FROM " + TABLE_NAME + " WHERE conversation_id = ?", conversationId);
    }

    @PreDestroy
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
    }

    // -------------------- 序列化 / 反序列化 --------------------

    private String extractContent(Message message) {
        if (message instanceof ToolResponseMessage toolMessage) {
            try {
                return MAPPER.writeValueAsString(toolMessage.getResponses());
            } catch (Exception e) {
                log.warn("序列化 ToolResponse 失败", e);
                return "[]";
            }
        }
        String text = message.getText();
        return text == null ? "" : text;
    }

    private String serializeMetadata(Message message) {
        try {
            return MAPPER.writeValueAsString(message.getMetadata());
        } catch (Exception e) {
            log.warn("序列化消息元数据失败", e);
            return "{}";
        }
    }

    private Message toMessage(String messageType, String content, String metadataJson) {
        Map<String, Object> metadata = parseMap(metadataJson);
        return switch (messageType) {
            case "USER" -> UserMessage.builder().text(content).metadata(metadata).build();
            case "SYSTEM" -> SystemMessage.builder().text(content).metadata(metadata).build();
            case "ASSISTANT" -> AssistantMessage.builder().content(content).properties(metadata).build();
            case "TOOL" -> ToolResponseMessage.builder()
                    .responses(parseToolResponses(content))
                    .metadata(metadata)
                    .build();
            default -> throw new IllegalArgumentException("未知消息类型: " + messageType);
        };
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            log.warn("反序列化消息元数据失败: {}", json, e);
            return Map.of();
        }
    }

    private List<ToolResponseMessage.ToolResponse> parseToolResponses(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<List<ToolResponseMessage.ToolResponse>>() {
            });
        } catch (Exception e) {
            log.warn("反序列化 ToolResponse 失败: {}", json, e);
            return List.of();
        }
    }
}
