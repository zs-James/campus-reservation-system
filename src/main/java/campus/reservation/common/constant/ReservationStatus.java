package campus.reservation.common.constant;

/**
 * 订单状态机
 *
 *   0 INIT       已创建、已预扣 Redis 库存，等待 MQ 落库确认
 *   1 RESERVED   已预约成功（MySQL 库存已扣、订单已生效）
 *   2 CANCELLED  用户取消
 *   3 EXPIRED    超时未签到/未支付，系统自动取消
 *   4 FAILED     落库失败（库存不足或重试耗尽），需要人工/DLQ 介入
 *
 * 合法流转：
 *   INIT -> RESERVED / CANCELLED / EXPIRED / FAILED
 *   RESERVED -> CANCELLED / EXPIRED
 *   其它状态都是终态，不允许再改
 */
public final class ReservationStatus {

    public static final int INIT = 0;
    public static final int RESERVED = 1;
    public static final int CANCELLED = 2;
    public static final int EXPIRED = 3;
    public static final int FAILED = 4;

    /** active_flag 取值：1 表示占用唯一索引，NULL 表示已释放 */
    public static final Integer ACTIVE = 1;

    private ReservationStatus() {
    }

    public static String desc(Integer status) {
        if (status == null) return "未知";
        return switch (status) {
            case INIT -> "处理中";
            case RESERVED -> "已预约";
            case CANCELLED -> "已取消";
            case EXPIRED -> "已过期";
            case FAILED -> "预约失败";
            default -> "未知";
        };
    }

    public static boolean isFinal(int status) {
        return status == CANCELLED || status == EXPIRED || status == FAILED;
    }
}
