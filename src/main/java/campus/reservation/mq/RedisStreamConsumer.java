package campus.reservation.mq;

import campus.reservation.common.constant.RedisConstants;
import campus.reservation.common.constant.ReservationStatus;
import campus.reservation.common.exception.BusinessException;
import campus.reservation.config.RedisStreamConfig;
import campus.reservation.entity.Reservation;
import campus.reservation.service.DlqService;
import campus.reservation.service.OrderTimeoutService;
import cn.hutool.json.JSONUtil;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 预约落库消费者（重构版）
 *
 * 修掉的问题：
 *   1. 扣库存和插入订单不在同一事务 -> 现在都交给 ReservationPersistService 的 @Transactional 方法；
 *   2. 扣库存没有 available > 0 条件 -> 已在 SQL 中加上，杜绝超卖；
 *   3. 业务失败也 ACK -> 现在只有 persist 正常返回才 ACK；
 *   4. "死信"只打日志 -> 现在真正写入 DlqService，写成功才 ACK；
 *   5. 重试次数到顶后没有 continue，还会继续 claim -> 已加 continue；
 *   6. 消费者名写死 consumer-1 -> 现在按 JVM/进程生成唯一名，多实例不会抢同一份 PEL。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisStreamConsumer {

    private static final int MAX_DELIVERY = 3;

    private final StringRedisTemplate stringRedisTemplate;
    private final ReservationPersistService persistService;
    private final DlqService dlqService;
    private final OrderTimeoutService orderTimeoutService;

    /** 唯一消费者名：多实例部署时不会互相覆盖 Pending 列表归属 */
    private final String consumerName = "consumer-" + ManagementFactory.getRuntimeMXBean().getName();

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "reservation-stream-consumer");
        t.setDaemon(true);
        return t;
    });

    @PostConstruct
    public void start() {
        executor.submit(this::loop);
        log.info("预约 Stream 消费者启动，consumerName={}", consumerName);
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    private void loop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream().read(
                        Consumer.from(RedisStreamConfig.GROUP_NAME, consumerName),
                        StreamReadOptions.empty().count(10).block(Duration.ofSeconds(2)),
                        StreamOffset.create(RedisStreamConfig.STREAM_KEY, ReadOffset.lastConsumed()));

                if (records != null) {
                    records.forEach(this::handle);
                }
            } catch (Exception e) {
                // 单次读失败不能让消费线程退出
                log.error("读取 Stream 异常，2 秒后重试", e);
                sleepQuietly(2000);
            }
        }
    }

    /** 处理一条消息：成功 ACK，失败保留在 Pending 等待重试 */
    private void handle(MapRecord<String, Object, Object> record) {
        Reservation reservation = null;
        try {
            String json = String.valueOf(record.getValue().get("reservationData"));
            reservation = JSONUtil.toBean(json, Reservation.class);

            persistService.persist(reservation);
            ack(record.getId().getValue());
        } catch (BusinessException e) {
            if (ReservationPersistService.ERR_STOCK_EMPTY.equals(e.getMessage())) {
                // 库存不足：重试没有意义，直接进死信并结束该订单
                log.warn("消息 {} 数据库库存不足，转入死信", record.getId());
                deadEnd(record, "DB_STOCK_EMPTY");
            } else if (ReservationPersistService.ERR_ORDER_EXPIRED.equals(e.getMessage())) {
                // 订单已过期：按 EXPIRED 收尾并归还 Redis 库存，然后 ACK，避免无意义重试
                if (reservation != null) {
                    orderTimeoutService.expire(reservation.getOrderNo());
                }
                ack(record.getId().getValue());
            } else {
                // 其它业务异常（订单不存在 / 状态已变）多数也不可重试，但保留重试机会
                log.warn("消息 {} 处理失败：{}", record.getId(), e.getMessage());
            }
        } catch (Exception e) {
            log.error("消息 {} 处理异常，等待重试", record.getId(), e);
        }
    }

    private void deadEnd(MapRecord<String, Object, Object> record, String reason) {
        try {
            Reservation reservation = JSONUtil.toBean(
                    String.valueOf(record.getValue().get("reservationData")), Reservation.class);
            dlqService.markFailed(reservation.getOrderNo(), reason);
            if (dlqService.push(record, reason)) {
                ack(record.getId().getValue());
            }
        } catch (Exception e) {
            log.error("转入死信失败，消息 {} 保持未 ACK", record.getId(), e);
        }
    }

    private void ack(String recordId) {
        stringRedisTemplate.opsForStream()
                .acknowledge(RedisStreamConfig.STREAM_KEY, RedisStreamConfig.GROUP_NAME, recordId);
    }

    /**
     * 处理 Pending List：每分钟扫描一次
     *  - 投递次数 >= 3：写死信 + ACK，然后 continue（原代码漏了 continue，会继续往下 claim）
     *  - 闲置超过 60s：claim 回来重新处理
     */
    @Scheduled(fixedDelay = 60_000)
    public void retryPending() {
        PendingMessages pending;
        try {
            pending = stringRedisTemplate.opsForStream().pending(
                    RedisStreamConfig.GROUP_NAME,
                    RedisStreamConfig.STREAM_KEY,
                    Range.unbounded(),
                    100L);
        } catch (Exception e) {
            log.error("读取 Pending 列表失败", e);
            return;
        }
        if (pending == null || pending.isEmpty()) {
            return;
        }

        for (PendingMessage pm : pending) {
            long deliveryCount = pm.getTotalDeliveryCount();

            if (deliveryCount >= MAX_DELIVERY) {
                List<MapRecord<String, Object, Object>> claimed = claim(pm);
                if (!claimed.isEmpty()) {
                    deadEnd(claimed.get(0), "RETRY_EXCEEDED:" + deliveryCount);
                }
                continue;   // 关键：处理完必须 continue，否则会继续走 claim 逻辑
            }

            if (pm.getElapsedTimeSinceLastDelivery().getSeconds() < 60) {
                continue;
            }
            List<MapRecord<String, Object, Object>> claimed = claim(pm);
            claimed.forEach(this::handle);
        }
    }

    private List<MapRecord<String, Object, Object>> claim(PendingMessage pm) {
        try {
            return stringRedisTemplate.opsForStream().claim(
                    RedisStreamConfig.STREAM_KEY,
                    RedisStreamConfig.GROUP_NAME,
                    consumerName,
                    Duration.ofSeconds(60),
                    pm.getId());
        } catch (Exception e) {
            log.error("认领消息 {} 失败", pm.getId(), e);
            return List.of();
        }
    }

    private void sleepQuietly(long millis) {
        try {
            TimeUnit.MILLISECONDS.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}


