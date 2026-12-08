package campus.reservation.config;

import campus.reservation.service.DlqService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Stream 基础配置
 *
 * 修正点：
 *  1. 原注释写"从最新开始"，代码却是 ReadOffset.from("0")（从最早开始）——注释和代码不一致。
 *     这里明确选择 from("0")：服务重启后历史消息会重投，靠消费者幂等去重，
 *     宁可重复处理，不可丢消息。如果你的业务允许丢，可以改 ReadOffset.latest()。
 *  2. 增加死信 Stream 的说明与常量。
 *  3. 日志换成 slf4j，不在控制台 print。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisStreamConfig {

    private final StringRedisTemplate stringRedisTemplate;

    /** 主消息流 */
    public static final String STREAM_KEY = "stream:reservation";
    /** 消费者组 */
    public static final String GROUP_NAME = "reservation-group";
    /** 死信流（定义在 DlqService，这里引用一下，避免两处写错） */
    public static final String DLQ_KEY = DlqService.DLQ_KEY;

    @PostConstruct
    public void initGroup() {
        try {
            stringRedisTemplate.opsForStream()
                    .createGroup(STREAM_KEY, ReadOffset.from("0"), GROUP_NAME);
            log.info("消费者组 {} 创建成功，起始位置 0（从头消费，依赖消费幂等）", GROUP_NAME);
        } catch (Exception e) {
            // BUSYGROUP: 组已存在，属于正常情况
            log.info("消费者组 {} 已存在，跳过创建", GROUP_NAME);
        }
    }
}

