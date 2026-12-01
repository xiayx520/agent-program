package com.xia.agentprogram.agent;


import com.xia.agentprogram.advisor.MyLoggerAdvisor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

@Component
public class CodeManus extends ToolCallAgent{

    public CodeManus(ToolCallback[] availableTools, ChatModel ollamaChatModel, ChatModel dashScopeChatModel) {
        // super() 必须是构造器第一条语句，chatOptions 只能在这里内联构建
        // 注意：chatOptions 要与下方启用的 ChatClient 保持一致
        // 当前使用 Ollama
        super(availableTools, OllamaChatOptions.builder().internalToolExecutionEnabled(false).build());
        // 切换为 DashScope 时改为：
        // super(availableTools, DashScopeChatOptions.builder().internalToolExecutionEnabled(false).build());

        this.setName("CodeManus");
        String SYSTEM_PROMPT = """  
                You are CodeManus, an all-capable AI assistant, aimed at solving any task presented by the user.
                You have various tools at your disposal that you can call upon to efficiently complete complex requests.
                You always answer in Chinese.
                """;
        this.setSystemPrompt(SYSTEM_PROMPT);
        String NEXT_STEP_PROMPT = """  
                Based on user needs, proactively select the most appropriate tool or combination of tools.
                For complex tasks, you can break down the problem and use different tools step by step to solve it.
                After using each tool, clearly explain the execution results and suggest the next steps.
                If you want to stop the interaction at any point, use the `terminate` tool/function call.
                """;
        this.setNextStepPrompt(NEXT_STEP_PROMPT);
        this.setMaxSteps(20);
        // 设置Ollama的ChatClient
        this.setChatClient(ChatClient.builder(ollamaChatModel)
                .defaultAdvisors(new MyLoggerAdvisor())
                .build());
        // 设置DashScope的ChatClient
//        this.setChatClient(ChatClient.builder(dashScopeChatModel)
//                .defaultAdvisors(new MyLoggerAdvisor())
//                .build());
    }
}
