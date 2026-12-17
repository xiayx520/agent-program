package com.xia.agentprogram.agent;


import com.xia.agentprogram.agent.model.AgentState;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.internal.StringUtil;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * 智能体基类，定义基本信息和多步骤执行流程
 */
@Data
@Slf4j
public abstract class BaseAgent {
    // 智能体名称
    private String name;
    // 系统提示
    private String systemPrompt;
    // 下一步提示
    private String nextStepPrompt;
    // 思考结果
    private String thinkResult;
    // 智能体状态
    private AgentState state = AgentState.IDLE;
    // 是否收到停止指令（停止后不再继续执行后续步骤）
    private volatile boolean cancelled = false;
    // 最大步骤数
    private int maxSteps = 20;
    // 当前步骤数
    private int currentStep = 0;
    // 消息列表
    private List<Message> messageList = new ArrayList<>();
    // 模型客户端
    private ChatClient chatClient;

    // 是否开启循环检测
    private boolean stuckDetection = true;

    // 陷入循环的处理次数
    private int stuckCount = 0;

    // 判定陷入循环的连续重复消息数阈值
    private int duplicateThreshold = 2;

    // 检测到循环时注入到下一步提示中的提示语
    private static final String STUCK_PROMPT_SUFFIX =
            "Observed duplicate responses. Consider new strategies and avoid repeating ineffective paths already attempted.";


    /**
     * 运行智能体，执行多步骤流程
     */
    public String run(String userPrompt) {
        cancelled = false;
        try {
            log.info("Starting agent {}", name);
            if (this.state != AgentState.IDLE) {
                throw new RuntimeException("Cannot run agent from state: " + this.state);
            }
            if (StringUtil.isBlank(userPrompt)) {
                throw new RuntimeException("Cannot run agent with empty user prompt");
            }

            state = AgentState.RUNNING;
            messageList.add(new UserMessage(userPrompt));
            List<String> results = new ArrayList<>();

            for (int i = 0; i < maxSteps && state != AgentState.FINISHED; i++){
                int stepNumber = i + 1;
                currentStep = stepNumber;
                log.info("Executing step {}/{}", stepNumber, maxSteps);

                String stepResult = step();
                String result = "Step " + stepNumber + ": " + stepResult;
                // 循环检测与处理
                if (isStuck()) {
                    handleStuckState();
                    result += " [检测到智能体陷入循环，已注入打破循环的提示]";
                }
                results.add(result);
            }
            if (currentStep >= maxSteps) {
                state = AgentState.FINISHED;
                results.add("Terminated: Reached max steps (" + maxSteps + ")");
            }
            return String.join("\n", results);
        } catch (RuntimeException e) {
            state = AgentState.ERROR;
            log.error("Agent {} 执行错误: {}", name, e.getMessage());
            return "Agent " + name + " 执行错误: " + e.getMessage();
        }finally {
            cleanup();
        }
    }

    /**
     * 运行智能体，执行多步骤流程，返回SseEmitter
     */
    public SseEmitter runWithSse(String userPrompt) {
        return runWithSse(userPrompt, null, null);
    }

    /**
     * 运行智能体，执行多步骤流程，返回SseEmitter
     *
     * @param initializer 异步任务启动前执行的初始化回调，用于注册 SSE 流和回调
     * @param onFinish    异步任务结束时的兜底清理回调
     */
    public SseEmitter runWithSse(String userPrompt, Consumer<SseEmitter> initializer, Runnable onFinish) {
        cancelled = false;
        SseEmitter emitter = new SseEmitter(600000L);

        if (initializer != null) {
            initializer.accept(emitter);
        }

        CompletableFuture.runAsync(() -> {
            try {
                log.info("Starting agent {}", name);
                if (this.state != AgentState.IDLE) {
                    emitter.send("Cannot run agent from state: " + this.state);
                    emitter.complete();
                    return;
                }
                if (StringUtil.isBlank(userPrompt)) {
                    emitter.send("Cannot run agent with empty user prompt");
                    emitter.complete();
                    return;
                }

                state = AgentState.RUNNING;
                messageList.add(new UserMessage(userPrompt));

                for (int i = 0; i < maxSteps && state != AgentState.FINISHED && !cancelled; i++){
                    int stepNumber = i + 1;
                    currentStep = stepNumber;
                    log.info("Executing step {}/{}", stepNumber, maxSteps);

                    String stepResult = step();
                    // 步骤执行期间可能收到停止指令，收到后不再继续输出
                    if (cancelled) {
                        break;
                    }
                    String result = "Step " + stepNumber + ": " + stepResult;
                    // 循环检测与处理
                    if (isStuck()) {
                        handleStuckState();
                        result += " [检测到智能体陷入循环，已注入打破循环的提示]";
                    }
                    emitter.send(result);
                    emitter.send(getName() + " 的思考结果: " + getThinkResult());
                }
                if (cancelled) {
                    log.info("Agent {} 已被手动停止", name);
                } else if (currentStep >= maxSteps) {
                    state = AgentState.FINISHED;
                    emitter.send("Terminated: Reached max steps (" + maxSteps + ")");
                }
                emitter.complete();
            } catch (RuntimeException | IOException e) {
                state = AgentState.ERROR;
                try {
                    emitter.send("Agent " + name + " 执行错误: " + e.getMessage());
                    emitter.complete();
                } catch (IOException ex) {
                    emitter.completeWithError(ex);
                }
            }finally {
                cleanup();
                if (onFinish != null) {
                    onFinish.run();
                }
            }
        });

        emitter.onTimeout(() -> {
            this.state = AgentState.ERROR;
            this.cleanup();
            log.warn("SSE connection timed out");
        });

        emitter.onCompletion(() -> {
            if (this.state == AgentState.RUNNING) {
                this.state = AgentState.FINISHED;
            }
            this.cleanup();
            log.info("SSE connection completed");
        });

        return emitter;
    }

    /**
     * 手动停止智能体：当前步骤执行完后不再继续，并关闭 SSE 输出。
     */
    public void cancel() {
        cancelled = true;
        log.info("Agent {} 收到停止指令", name);
    }


    /**
     * 智能体的一步执行步骤，具体步骤由子类实现
     */
    public abstract String step();

    /**
     * 循环检测：判断智能体是否陷入循环。
     * 统计与最后一条助手消息内容相同的连续助手消息数量，
     * 达到阈值（duplicateThreshold）则判定陷入循环。
     */
    public boolean isStuck() {
        if (!stuckDetection || messageList.size() < duplicateThreshold) {
            return false;
        }
        // 找到最后一条助手消息
        AssistantMessage lastAssistant = null;
        for (int i = messageList.size() - 1; i >= 0; i--) {
            Message msg = messageList.get(i);
            if (msg instanceof AssistantMessage assistantMessage) {
                lastAssistant = assistantMessage;
                break;
            }
        }
        if (lastAssistant == null || lastAssistant.getText() == null || lastAssistant.getText().isEmpty()) {
            return false;
        }
        // 从后往前统计连续内容相同的助手消息数量
        int duplicateCount = 0;
        for (int i = messageList.size() - 2; i >= 0; i--) {
            Message msg = messageList.get(i);
            if (msg instanceof AssistantMessage assistantMessage) {
                if (Objects.equals(assistantMessage.getText(), lastAssistant.getText())) {
                    duplicateCount++;
                } else {
                    break;
                }
            }
        }
        return duplicateCount >= duplicateThreshold;
    }

    /**
     * 循环处理：检测到陷入循环时，向下一步提示注入带随机噪声的提示语，
     * 引导模型尝试新策略，打破无效的重复路径。
     */
    public void handleStuckState() {
        stuckCount++;
        String stuckComponent = addNoiseToPrompt(STUCK_PROMPT_SUFFIX);
        setNextStepPrompt(stuckComponent + "\n" + getNextStepPrompt());
        log.warn("智能体 {} 陷入循环。当前步骤: {}/{}, 循环处理次数: {}",
                name, currentStep, maxSteps, stuckCount);
    }

    /**
     * 为提示语添加随机噪声，避免模型对相同提示产生相同的重复响应
     */
    private String addNoiseToPrompt(String prompt) {
        String noise = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        return prompt + " [NB: noise=" + noise + "]";
    }


    /**
     * 清理操作，可以在步骤完成后执行一些清理工作
     */
    protected void cleanup() {
        log.info("Cleaning up agent {}", name);
        messageList.clear();
        state = AgentState.IDLE;
        currentStep = 0;
        stuckCount = 0;
        chatClient = null;
        log.info("Agent {} cleaned up", name);
    }

}
