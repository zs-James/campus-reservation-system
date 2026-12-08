package campus.reservation.mq;

import campus.reservation.common.constant.RedisConstants;
import campus.reservation.service.OrderTimeoutService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingDeque;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 延迟队列消费者（重构版）
 *
 * 修掉的问题：
 *   1. 原来 @Transactional 加在 private + 自调用方法上，事务不生效 -> 现在委托给 OrderTimeoutService；
 *   2. 原来只 catch InterruptedException，其它异常（比如 NPE）会让线程直接退出，
 *      从此再没有任何订单被关单 -> 现在 catch Throwable 并继续循环；
 *   3. 删掉无用 import（org.apache.tomcat.util.descriptor.web.WebXml）。
 *
 * 另外：take() 本身支持阻塞中断，无需 while(true) + sleep。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeConsumer {

    private final RedissonClient redissonClient;
    private final OrderTimeoutService orderTimeoutService;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "order-timeout-consumer");
        t.setDaemon(true);
        return t;
    });

    @PostConstruct
    public void start() {
        executor.submit(this::loop);
        log.info("Redisson 延迟队列（订单超时）监听启动");
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    private void loop() {
        RBlockingDeque<Object> deque = redissonClient.getBlockingDeque(RedisConstants.ORDER_DELAY_QUEUE);
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Object orderNo = deque.take();
                if (orderNo == null) {
                    continue;
                }
                log.info("超时订单出队：{}", orderNo);
                orderTimeoutService.expire(orderNo.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                // 单条订单异常绝不能让监听线程死掉
                log.error("处理超时订单异常，继续监听", t);
            }
        }
    }
}
