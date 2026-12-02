package com.xia.agentprogram.stream;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Sinks;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 记录进行中的流式回复，供停止接口按 streamId 主动中断输出。
 */
@Component
@Slf4j
public class SseStreamManager {

    private final ConcurrentMap<String, StreamHandle> streams = new ConcurrentHashMap<>();

    private record StreamHandle(SseEmitter emitter, Runnable cancelTask) {
    }

    /**
     * 注册基于 SseEmitter 的流。
     *
     * @param streamId   前端生成的流标识
     * @param emitter    对应的 SSE 连接
     * @param cancelTask 中断上游输出的任务（取消 Flux 订阅 / 取消智能体执行）
     */
    public void registerEmitter(String streamId, SseEmitter emitter, Runnable cancelTask) {
        streams.put(streamId, new StreamHandle(emitter, cancelTask));
        log.info("SSE 流已注册, streamId={}", streamId);
    }

    /**
     * 注册基于 Flux 的流，返回的信号一旦发出即可让主流程结束。
     */
    public Sinks.One<String> registerFlux(String streamId) {
        Sinks.One<String> cancelSink = Sinks.one();
        streams.put(streamId, new StreamHandle(null, () -> cancelSink.tryEmitValue("stop")));
        log.info("Flux 流已注册, streamId={}", streamId);
        return cancelSink;
    }

    /**
     * 停止指定流：执行取消任务并关闭 SSE 连接。
     *
     * @return true 表示找到并取消了进行中的流
     */
    public boolean cancel(String streamId) {
        StreamHandle handle = streams.remove(streamId);
        if (handle == null) {
            log.info("未找到可停止的流, streamId={}", streamId);
            return false;
        }
        try {
            handle.cancelTask().run();
        } catch (Exception e) {
            log.warn("停止流时出错, streamId={}", streamId, e);
        }
        if (handle.emitter() != null) {
            handle.emitter().complete();
        }
        log.info("流已停止, streamId={}", streamId);
        return true;
    }

    public void unregister(String streamId) {
        streams.remove(streamId);
        log.info("流已注销, streamId={}", streamId);
    }
}
