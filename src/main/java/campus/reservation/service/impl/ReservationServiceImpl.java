package campus.reservation.service.impl;

import campus.reservation.common.constant.RedisConstants;
import campus.reservation.common.constant.ReservationStatus;
import campus.reservation.common.exception.BusinessException;
import campus.reservation.common.result.PageResult;
import campus.reservation.common.utils.OrderNoUtil;
import campus.reservation.common.utils.UserContext;
import campus.reservation.config.RedisStreamConfig;
import campus.reservation.dto.AdminReservationQueryDTO;
import campus.reservation.dto.ReservationCreateDTO;
import campus.reservation.dto.ReservationQueryDto;
import campus.reservation.entity.Reservation;
import campus.reservation.entity.TimeSlot;
import campus.reservation.entity.Venue;
import campus.reservation.entity.VenueSlotStock;
import campus.reservation.mapper.ReservationMapper;
import campus.reservation.mapper.TimeSlotMapper;
import campus.reservation.mapper.VenueMapper;
import campus.reservation.mapper.VenueSlotStockMapper;
import campus.reservation.service.ReservationService;
import campus.reservation.vo.ReservationVO;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingDeque;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RedissonClient;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 预约核心服务（重构版）
 *
 * 核心变化：
 * 1. 下单改为"预创建 INIT 订单 + 异步确认"，接口不再依赖异步写入后读 id（原来会返回 id=null）；
 * 2. 消息发送移到事务提交之后（afterCommit），避免"消息先到、事务未提交"导致消费者查不到订单；
 * 3. 幂等查询加入 userId，避免不同用户用同一个 idempotencyKey 互相干扰；
 * 4. 数据库唯一索引兜底（uk_user_slot_active），重复预约不再只靠 selectCount 判断；
 * 5. 所有 RuntimeException 换成 BusinessException，并删掉两个会导致编译失败的无用 import。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationServiceImpl implements ReservationService {

    private final ReservationMapper reservationMapper;
    private final VenueSlotStockMapper venueSlotStockMapper;
    private final VenueMapper venueMapper;
    private final TimeSlotMapper timeSlotMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> stockDecutScript;
    private final RedissonClient redissonClient;

    /** 订单有效期（分钟）：超时未签到自动释放 */
    private static final int EXPIRE_MINUTES = 15;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReservationVO makeReservation(ReservationCreateDTO dto) {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BusinessException("未登录");
        }

        // 1. 幂等：同一个用户 + 同一个 key，直接返回已有订单（必须带 userId 条件）
        Reservation exist = reservationMapper.selectOne(new LambdaQueryWrapper<Reservation>()
                .eq(Reservation::getUserId, userId)
                .eq(Reservation::getIdempotencyKey, dto.getIdempotencyKey())
                .last("limit 1"));
        if (exist != null) {
            log.info("幂等命中，直接返回已有订单 orderNo={}", exist.getOrderNo());
            return toVO(exist);
        }

        // 2. Redis 预扣库存（高并发第一道闸门）
        String stockKey = stockKey(dto.getVenueId(), dto.getReserveDate().toString(), dto.getSlotId());
        Long result = stringRedisTemplate.execute(stockDecutScript, Collections.singletonList(stockKey), "1");
        int value = result == null ? -9 : result.intValue();
        if (value != 1) {
            throw new BusinessException(switch (value) {
                case -1 -> "库存尚未初始化，请稍后再试";
                case 0 -> "手慢了，该时段已经被抢光了";
                default -> "系统繁忙，请稍后再试";
            });
        }

        // 3. 预创建订单（INIT），此处只写数据库，不做任何远程调用
        Reservation reservation = Reservation.builder()
                .orderNo(OrderNoUtil.generateOrderNo())
                .userId(userId)
                .venueId(dto.getVenueId())
                .reserveDate(dto.getReserveDate())
                .slotId(dto.getSlotId())
                .status(ReservationStatus.INIT)
                .activeFlag(ReservationStatus.ACTIVE)
                .idempotencyKey(dto.getIdempotencyKey())
                .expireTime(LocalDateTime.now().plusMinutes(EXPIRE_MINUTES))
                .createTime(LocalDateTime.now())
                .updateTime(LocalDateTime.now())
                .build();

        try {
            reservationMapper.insert(reservation);
        } catch (DuplicateKeyException e) {
            // 唯一索引 uk_user_slot_active 命中：同一用户同一时段已有有效订单
            incrementRedisStock(stockKey, 1);
            throw new BusinessException("您已经预约过该场地的这个时间段了，请勿重复预约");
        } catch (RuntimeException e) {
            incrementRedisStock(stockKey, 1);
            throw e;
        }

        // 4. 事务提交后再发消息 + 投递延迟队列（关键：必须先提交）
        final Reservation saved = reservation;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishAfterCommit(saved);
                }
            });
        } else {
            publishAfterCommit(saved);
        }

        // 5. 立即返回 INIT 订单，前端拿 orderNo 轮询
        return toVO(reservation);
    }

    /**
     * 事务提交后的动作：发 Stream + 投递延迟队列 + 清缓存 + 排行榜
     * 这里任何一步失败都不能回滚数据库（事务已提交），交给定时任务补偿。
     */
    private void publishAfterCommit(Reservation reservation) {
        try {
            Map<String, String> message = new HashMap<>();
            message.put("reservationData", JSONUtil.toJsonStr(reservation));
            stringRedisTemplate.opsForStream().add(RedisStreamConfig.STREAM_KEY, message);

            RBlockingDeque<Object> blockingDeque =
                    redissonClient.getBlockingDeque(RedisConstants.ORDER_DELAY_QUEUE);
            RDelayedQueue<Object> delayedQueue = redissonClient.getDelayedQueue(blockingDeque);
            delayedQueue.offer(reservation.getOrderNo(), EXPIRE_MINUTES, TimeUnit.MINUTES);

            stringRedisTemplate.delete(RedisConstants.VENUE_SLOTS_PREFIX
                    + reservation.getVenueId() + ":" + reservation.getReserveDate());
            stringRedisTemplate.opsForZSet().incrementScore(
                    RedisConstants.HOT_RANK_KEY, reservation.getVenueId().toString(), 1);
        } catch (Exception e) {
            // 记录后由 OrderTimeoutScanTask 兜底重投（status=0 且超过 3 分钟未处理）
            log.error("订单 {} 消息投递失败，等待定时任务补偿", reservation.getOrderNo(), e);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelReservation(Long reservationId) {
        Long userId = UserContext.getUserId();
        Reservation reservation = reservationMapper.selectById(reservationId);
        if (reservation == null) {
            throw new BusinessException("预约不存在");
        }
        if (!reservation.getUserId().equals(userId)) {
            throw new BusinessException("无权取消他人的预约");
        }

        // 分两步条件更新，避免"读到 INIT、更新时已变 RESERVED"导致 MySQL 库存漏回补：
        // 1. 先按 RESERVED 取消，命中说明 MySQL 库存已扣，必须回补；
        // 2. 没命中再按 INIT 取消，此时 MySQL 库存从未扣过，只回补 Redis。
        int rows = cancelWithStatus(reservationId, ReservationStatus.RESERVED);
        boolean refundDbStock = rows > 0;
        if (rows == 0) {
            rows = cancelWithStatus(reservationId, ReservationStatus.INIT);
        }
        if (rows == 0) {
            throw new BusinessException("当前状态不可取消");
        }

        if (refundDbStock) {
            venueSlotStockMapper.update(null, new LambdaUpdateWrapper<VenueSlotStock>()
                    .setSql("available = available + 1")
                    .eq(VenueSlotStock::getVenueId, reservation.getVenueId())
                    .eq(VenueSlotStock::getReserveDate, reservation.getReserveDate())
                    .eq(VenueSlotStock::getSlotId, reservation.getSlotId()));
        }

        // Redis 库存：下单时一定预扣过，这里必须回补
        incrementRedisStock(stockKey(reservation.getVenueId(),
                reservation.getReserveDate().toString(), reservation.getSlotId()), 1);

        stringRedisTemplate.delete(RedisConstants.VENUE_SLOTS_PREFIX
                + reservation.getVenueId() + ":" + reservation.getReserveDate());
        stringRedisTemplate.opsForZSet().incrementScore(
                RedisConstants.HOT_RANK_KEY, reservation.getVenueId().toString(), -1);
    }

    @Override
    public PageResult getMyReservations(ReservationQueryDto queryDto) {
        Page<Reservation> page = new Page<>(queryDto.getPage(), queryDto.getPageSize());
        reservationMapper.selectPage(page, new LambdaQueryWrapper<Reservation>()
                .eq(Reservation::getUserId, UserContext.getUserId())
                .eq(queryDto.getStatus() != null, Reservation::getStatus, queryDto.getStatus())
                .orderByDesc(Reservation::getCreateTime));

        page.convert(this::toVO);
        return new PageResult(page.getTotal(), page.getRecords());
    }

    @Override
    public ReservationVO reservationVOResult(Long id) {
        // 原来先 venueMapper.selectById(reservation.getVenueId())，reservation 为 null 时直接 NPE
        Reservation reservation = reservationMapper.selectById(id);
        if (reservation == null) {
            throw new BusinessException("预约不存在");
        }
        if (!reservation.getUserId().equals(UserContext.getUserId())) {
            throw new BusinessException("无权查看该预约");
        }
        return toVO(reservation);
    }

    @Override
    public ReservationVO getByOrderNo(String orderNo) {
        Reservation reservation = reservationMapper.selectOne(new LambdaQueryWrapper<Reservation>()
                .eq(Reservation::getOrderNo, orderNo).last("limit 1"));
        if (reservation == null) {
            throw new BusinessException("订单不存在");
        }
        if (!reservation.getUserId().equals(UserContext.getUserId())) {
            throw new BusinessException("无权查看该订单");
        }
        return toVO(reservation);
    }

    @Override
    public PageResult page(AdminReservationQueryDTO queryDTO) {
        Page<ReservationVO> page = new Page<>(queryDTO.getPage(), queryDTO.getPageSize());
        reservationMapper.selectAdminReservationPage(page, queryDTO);
        return new PageResult(page.getTotal(), page.getRecords());
    }

    // ---------------------------------------------------------------- helpers

    /** 条件取消：只有当前状态等于 expectedStatus 才会更新，返回受影响行数 */
    private int cancelWithStatus(Long reservationId, int expectedStatus) {
        return reservationMapper.update(null, new LambdaUpdateWrapper<Reservation>()
                .set(Reservation::getStatus, ReservationStatus.CANCELLED)
                .set(Reservation::getActiveFlag, null)
                .set(Reservation::getCancelReason, "用户主动取消")
                .set(Reservation::getUpdateTime, LocalDateTime.now())
                .eq(Reservation::getId, reservationId)
                .eq(Reservation::getStatus, expectedStatus));
    }

    private String stockKey(Long venueId, String date, Long slotId) {
        return RedisConstants.STOCK_VENUE_PREFIX + venueId + ":date:" + date + ":slot:" + slotId;
    }

    private void incrementRedisStock(String stockKey, long delta) {
        try {
            stringRedisTemplate.opsForValue().increment(stockKey, delta);
        } catch (Exception e) {
            log.error("回补 Redis 库存失败，key={}，需要人工核对", stockKey, e);
        }
    }

    /** 统一的对象组装，所有查询都走这里，避免各处写法不一致 */
    private ReservationVO toVO(Reservation reservation) {
        ReservationVO vo = new ReservationVO();
        vo.setId(reservation.getId());
        vo.setOrderNo(reservation.getOrderNo());
        vo.setVenueId(reservation.getVenueId());
        vo.setReservationDate(reservation.getReserveDate());
        vo.setStatus(reservation.getStatus());
        vo.setStatusDesc(ReservationStatus.desc(reservation.getStatus()));
        vo.setCreateTime(reservation.getCreateTime());

        Venue venue = venueMapper.selectById(reservation.getVenueId());
        if (venue != null) {
            vo.setVenueName(venue.getName());
            vo.setVenueLocation(venue.getLocation());
        }
        TimeSlot slot = timeSlotMapper.selectById(reservation.getSlotId());
        if (slot != null) {
            vo.setSlotLabel(slot.getLabel());
            vo.setStartTime(slot.getStartTime() == null ? null : slot.getStartTime().toString());
            vo.setEndTime(slot.getEndTime() == null ? null : slot.getEndTime().toString());
        }
        return vo;
    }
}
