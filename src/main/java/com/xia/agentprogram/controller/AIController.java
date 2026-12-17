package com.xia.agentprogram.controller;

import com.xia.agentprogram.agent.CodeManus;
import com.xia.agentprogram.app.LoveApp;
import com.xia.agentprogram.exception.ErrorCode;
import com.xia.agentprogram.result.BaseResponse;
import com.xia.agentprogram.result.ResultUtils;
import com.xia.agentprogram.stream.SseStreamManager;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.io.IOException;
import java.util.UUID;

@RestController
@Slf4j
@RequestMapping("/ai")
public class AIController {
    @Resource
    private LoveApp loveApp;

    @Resource
    private ToolCallback[] allTools;

    @Resource
    private ChatModel dashScopeChatModel;

    @Resource
    private ChatModel ollamaChatModel;

    @Resource
    private SseStreamManager sseStreamManager;


    /**
     * 同步调用
     */
    @GetMapping("/love_app/chat/sync")
    public BaseResponse<String> doChatWithLoveAppSync(String message, String chatId) {
        if (message == null || chatId == null || message.isEmpty() || chatId.isEmpty()) {
            return ResultUtils.error(ErrorCode.PARAMS_ERROR, "message or chatId is empty");
        }
        log.info("doChatWithLoveAppSync message:{}, chatId:{}", message, chatId);
        return ResultUtils.success(loveApp.useChat(message, chatId));
    }

    /**
     * 流式调用
     */
    @GetMapping(value = "/love_app/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> doChatWithLoveAppStream(String message, String chatId, String streamId) {
        if (message == null || chatId == null || message.isEmpty() || chatId.isEmpty())
            return Flux.just("message or chatId is empty");
        log.info("doChatWithLoveAppStream message:{}, chatId:{}, streamId:{}", message, chatId, streamId);
        String sid = resolveStreamId(streamId);
        Sinks.One<String> cancelSink = sseStreamManager.registerFlux(sid);
        return loveApp.useChatByStream(message, chatId)
                .takeUntilOther(cancelSink.asMono())
                .doFinally(signal -> sseStreamManager.unregister(sid));
    }


    @GetMapping(value = "/love_app/chat/sse", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> doChatWithLoveAppSSE(String message, String chatId, String streamId) {
        if (message == null || chatId == null || message.isEmpty() || chatId.isEmpty())
            return Flux.just(ServerSentEvent.<String>builder()
                    .event("error")
                    .data("message or chatId is empty")
                    .build());
        log.info("doChatWithLoveAppSSE message:{}, chatId:{}, streamId:{}", message, chatId, streamId);
        String sid = resolveStreamId(streamId);
        Sinks.One<String> cancelSink = sseStreamManager.registerFlux(sid);
        return loveApp.useChatByStream(message, chatId)
                .takeUntilOther(cancelSink.asMono())
                .doFinally(signal -> sseStreamManager.unregister(sid))
                .map(chunk -> ServerSentEvent.<String>builder()
                        .data(chunk)
                        .build());
    }


    @GetMapping("/love_app/chat/emitter")
    public SseEmitter doChatWithLoveAppSseEmitter(String message, String chatId, String streamId) {
        if (message == null || chatId == null || message.isEmpty() || chatId.isEmpty()){
            SseEmitter emitter = new SseEmitter(180000L);
            try {
                emitter.send("message or chatId is empty");
                emitter.complete();
            } catch (IOException e) {
                emitter.completeWithError(e);
            }
            return emitter;
        }
        log.info("doChatWithLoveAppSseEmitter message:{}, chatId:{}, streamId:{}", message, chatId, streamId);
        String sid = resolveStreamId(streamId);
        SseEmitter emitter = new SseEmitter(180000L);
        Disposable disposable = loveApp.useChatByStream(message, chatId)
                .subscribe(
                        chunk -> {
                            try {
                                emitter.send(chunk);
                            } catch (IOException e) {
                                emitter.completeWithError(e);
                            }
                        },
                        emitter::completeWithError,
                        emitter::complete
                );
        sseStreamManager.registerEmitter(sid, emitter, disposable::dispose);
        emitter.onCompletion(() -> sseStreamManager.unregister(sid));
        emitter.onTimeout(() -> sseStreamManager.unregister(sid));
        emitter.onError(e -> sseStreamManager.unregister(sid));
        return emitter;
    }

    @GetMapping("/chat/manus")
    public SseEmitter doChatWithManus(String message, String streamId) {
        SseEmitter emptyEmitter = new SseEmitter(360000L);
        if (message == null || message.isEmpty()) {
            try {
                emptyEmitter.send("message or chatId is empty");
                emptyEmitter.complete();
            } catch (IOException e) {
                emptyEmitter.completeWithError(e);
            }
            return emptyEmitter;
        }
        log.info("doChatWithManus message:{}, streamId:{}", message, streamId);
        String sid = resolveStreamId(streamId);
        CodeManus manus = new CodeManus(allTools, ollamaChatModel, dashScopeChatModel);
        return manus.runWithSse(
                message,
                emitter -> {
                    sseStreamManager.registerEmitter(sid, emitter, manus::cancel);
                    emitter.onCompletion(() -> sseStreamManager.unregister(sid));
                    emitter.onTimeout(() -> sseStreamManager.unregister(sid));
                    emitter.onError(e -> sseStreamManager.unregister(sid));
                },
                () -> sseStreamManager.unregister(sid)
        );
    }

    /**
     * 手动停止 AI 回复：中断对应 streamId 的流式输出。
     */
    @PostMapping("/chat/stop")
    public BaseResponse<String> stopChat(String streamId) {
        if (streamId == null || streamId.isEmpty()) {
            return ResultUtils.error(ErrorCode.PARAMS_ERROR, "streamId is empty");
        }
        log.info("收到停止请求, streamId={}", streamId);
        boolean result = sseStreamManager.cancel(streamId);
        if (!result) {
            return ResultUtils.error(ErrorCode.NOT_FOUND_ERROR, "未找到可停止的流");
        }
        return ResultUtils.success("停止成功");
    }

    private String resolveStreamId(String streamId) {
        return (streamId == null || streamId.isBlank()) ? UUID.randomUUID().toString() : streamId;
    }

}
