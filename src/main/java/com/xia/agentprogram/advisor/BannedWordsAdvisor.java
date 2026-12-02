package com.xia.agentprogram.advisor;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.Ordered;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Validates user input and model output against a configurable banned-word list.
 * A match short-circuits the advisor chain and returns a rejection message instead
 * of calling the chat model.
 */
@Slf4j
public class BannedWordsAdvisor implements CallAdvisor, StreamAdvisor {

    private static final String BLOCKED_CONTEXT_KEY = BannedWordsAdvisor.class.getName() + ".blocked";

    /** Demo word list; pass a custom collection to the constructor for real scenarios. */
    private static final Set<String> DEFAULT_BANNED_WORDS = Set.of("赌博", "毒品", "暴力", "诈骗", "代考", "作弊");

    private final Set<String> bannedWords;

    public BannedWordsAdvisor() {
        this(DEFAULT_BANNED_WORDS);
    }

    public BannedWordsAdvisor(Collection<String> bannedWords) {
        if (bannedWords == null) {
            throw new IllegalArgumentException("bannedWords must not be null");
        }
        this.bannedWords = bannedWords.stream()
                .filter(StringUtils::hasText)
                .map(word -> word.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        if (this.bannedWords.isEmpty()) {
            throw new IllegalArgumentException("bannedWords must not be empty");
        }
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest chatClientRequest, CallAdvisorChain callAdvisorChain) {
        String inputHit = findBannedWord(userText(chatClientRequest.prompt()));
        if (inputHit != null) {
            log.warn("Blocked user input, banned word: {}", inputHit);
            return blockedResponse(chatClientRequest, inputHit);
        }

        ChatClientResponse response = callAdvisorChain.nextCall(chatClientRequest);
        String outputHit = findBannedWord(responseText(response));
        if (outputHit != null) {
            log.warn("Blocked model output, banned word: {}", outputHit);
            return blockedResponse(chatClientRequest, outputHit);
        }
        return response;
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest chatClientRequest, StreamAdvisorChain streamAdvisorChain) {
        String inputHit = findBannedWord(userText(chatClientRequest.prompt()));
        if (inputHit != null) {
            log.warn("Blocked user input, banned word: {}", inputHit);
            return Flux.just(blockedResponse(chatClientRequest, inputHit));
        }

        // Accumulate chunks so banned words split across stream chunks are still detected.
        StringBuilder accumulatedOutput = new StringBuilder();
        AtomicBoolean blocked = new AtomicBoolean(false);
        return streamAdvisorChain.nextStream(chatClientRequest)
                .map(response -> {
                    if (blocked.get()) {
                        return response;
                    }
                    String text = responseText(response);
                    if (StringUtils.hasText(text)) {
                        accumulatedOutput.append(text);
                        String outputHit = findBannedWord(accumulatedOutput.toString());
                        if (outputHit != null) {
                            blocked.set(true);
                            log.warn("Blocked model output, banned word: {}", outputHit);
                            return blockedResponse(chatClientRequest, outputHit);
                        }
                    }
                    return response;
                })
                .takeUntil(response -> isBlockedResponse(response));
    }

    /**
     * Return the first banned word found in the text, or null if none.
     */
    private String findBannedWord(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String lowerText = text.toLowerCase(Locale.ROOT);
        for (String word : bannedWords) {
            if (lowerText.contains(word)) {
                return word;
            }
        }
        return null;
    }

    private String userText(Prompt prompt) {
        if (prompt == null) {
            return null;
        }
        return prompt.getUserMessages().stream()
                .map(message -> message.getText())
                .filter(StringUtils::hasText)
                .collect(Collectors.joining("\n"));
    }

    private String responseText(ChatClientResponse response) {
        if (response == null || response.chatResponse() == null) {
            return null;
        }
        return response.chatResponse().getResults().stream()
                .findFirst()
                .map(generation -> generation.getOutput().getText())
                .orElse(null);
    }

    private ChatClientResponse blockedResponse(ChatClientRequest request, String bannedWord) {
        String text = "抱歉，内容包含违禁词「" + bannedWord + "」，请求已被拦截。";
        ChatResponse chatResponse = ChatResponse.builder()
                .generations(List.of(new Generation(new AssistantMessage(text))))
                .build();
        Map<String, Object> context = request.context() == null
                ? new HashMap<>()
                : new HashMap<>(request.context());
        context.put(BLOCKED_CONTEXT_KEY, true);
        return ChatClientResponse.builder()
                .chatResponse(chatResponse)
                .context(context)
                .build();
    }

    private boolean isBlockedResponse(ChatClientResponse response) {
        Map<String, Object> context = response.context();
        return context != null && Boolean.TRUE.equals(context.get(BLOCKED_CONTEXT_KEY));
    }

    @Override
    public String getName() {
        return this.getClass().getSimpleName();
    }

    @Override
    public int getOrder() {
        // Run before chat memory and logging advisors, so blocked requests are not persisted.
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
