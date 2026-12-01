package com.xia.agentprogram.agent;


import cn.hutool.core.collection.CollUtil;
import com.xia.agentprogram.agent.model.AgentState;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Data
@EqualsAndHashCode(callSuper = true)
public class ToolCallAgent extends ReActAgent{

    // 可用工具回调数组
    private final ToolCallback[] availableTools;

    // 工具调用信息响应（需要调用工具的信息）
    private ChatResponse toolCallChatResponse;

    // 工具调用管理器（用于管理工具调用）
    private final ToolCallingManager toolCallingManager;

    // 禁用Spring AI的工具调用功能
    private final ChatOptions chatOptions;

    // 连续无工具调用的轮数
    private int noToolCallCount = 0;

    // 连续无工具调用达到该轮数后自动结束交互（兜底机制，防止模型忘记调用 terminate 导致空跑 maxSteps）
    private int noToolCallFinishThreshold = 1;

    public ToolCallAgent(ToolCallback[] availableTools) {
        this.availableTools = availableTools;
        this.toolCallingManager = ToolCallingManager.builder().build();
        this.chatOptions = OllamaChatOptions.builder().internalToolExecutionEnabled(false).build();
//        this.chatOptions = DashScopeChatOptions.builder().internalToolExecutionEnabled(false).build();
    }


    // 思考方法
    @Override
    public boolean think() {
        //1. 校验提示词
        if (getNextStepPrompt() != null && !getNextStepPrompt().isEmpty()) {
            UserMessage userMessage = new UserMessage(getNextStepPrompt());
            getMessageList().add(userMessage);
        }
        //2. 向AI发送消息, 获取响应
        List<Message> messageList = getMessageList();
        Prompt prompt = new Prompt(messageList, chatOptions);
        try {
            ChatResponse chatResponse = getChatClient().prompt(prompt)
                    .system(getSystemPrompt())
                    .toolCallbacks(availableTools)
                    .call()
                    .chatResponse();
            this.toolCallChatResponse = chatResponse;
            //3. 解析响应内容，获取助手消息和工具调用信息
            AssistantMessage assistantMessage = Objects.requireNonNull(chatResponse).getResult().getOutput();
            setThinkResult(assistantMessage.getText());
            List<AssistantMessage.ToolCall> toolCallList = assistantMessage.getToolCalls();
            log.info("{}的思考: {}", getName(), getThinkResult());
            log.info("{}调用的工具数: {}", getName(), toolCallList.size());
            String toolCallInfo = toolCallList.stream()
                    .map(toolCall -> String.format("工具调用名称: %s, 工具调用参数: %s",
                            toolCall.name(),
                            toolCall.arguments()))
                    .collect(Collectors.joining("\n"));
            log.info("{}调用的工具信息: {}", getName(), toolCallInfo);
            if (toolCallList.isEmpty()) {
                log.info("{}没有调用工具", getName());
                getMessageList().add(assistantMessage);
                // 兜底机制：连续多轮无工具调用时，视为任务完成，自动结束交互
                noToolCallCount++;
                if (noToolCallCount >= noToolCallFinishThreshold) {
                    log.info("{}连续 {} 轮没有调用工具，视为任务完成，自动结束交互", getName(), noToolCallCount);
                    setState(AgentState.FINISHED);
                }
                return false;
            }
            // 有工具调用时重置计数
            noToolCallCount = 0;
            return true;
        } catch (Exception e) {
            log.error("{}的思考过程遇到了问题: {}", getName(), e.getMessage());
            getMessageList().add(new AssistantMessage("处理时遇到错误: " + e.getMessage()));
            return false;
        }
    }

    // 行动方法
    @Override
    public String act() {
        if (!toolCallChatResponse.hasToolCalls()){
            return "没有调用工具";
        }
        Prompt prompt = new Prompt(getMessageList(), chatOptions);
        ToolExecutionResult toolExecutionResult = toolCallingManager.executeToolCalls(prompt, toolCallChatResponse);
        setMessageList(toolExecutionResult.conversationHistory());
        ToolResponseMessage toolResponseMessage = (ToolResponseMessage) CollUtil.getLast(toolExecutionResult.conversationHistory());
        String results = toolResponseMessage.getResponses().stream()
                .map(response -> "工具 " + response.name() + " 完成了它的任务！结果: " + response.responseData())
                .collect(Collectors.joining("\n"));

        boolean terminateToolCalled = toolResponseMessage.getResponses().stream()
                .anyMatch(response -> "doTerminate".equals(response.name()));
        if (terminateToolCalled) {
            setState(AgentState.FINISHED);
        }

        log.info(results);
        return results;
    }

    /**
     * 清理操作，重置兜底机制的计数
     */
    @Override
    protected void cleanup() {
        super.cleanup();
        this.noToolCallCount = 0;
    }

}
