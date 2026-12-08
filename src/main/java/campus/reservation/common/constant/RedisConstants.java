package campus.reservation.common.constant;

import io.netty.util.internal.ThreadLocalRandom;


public class RedisConstants {

    /*public static final String VENUE_DETAIL_PREFIX = "venue:detail:";
    //防雪崩：过期时间 = 30分钟 + 0~5分钟随机值
    public static final Long CACHE_NULL_TTL = 30L + ThreadLocalRandom.current().nextLong(6);
    public static final String  VENUE_SLOTS_PREFIX = "venue:slots:";
    public static final Long SLOT_NULL_TTL = 10L;
    public static final String RESERVATION_PREFIX = "reservation:";
    //放穿透
    public static final Long EMPTY_TTL = 2L;
    public static final String STOCK_VENUE_PREFIX = "stock:venue:";
    //分布式锁(用于预热库存)
    public static final String LOCK_PREHEAT_STOCK = "lock:task:preheat_stock";
    public static final String HOT_RANK_KEY = "rank:venue:hot";
    // 订单超时延迟队列的 Key
    public static final String ORDER_DELAY_QUEUE = "queue:order:delay";*/

    public static final String VENUE_DETAIL_PREFIX = "venue:detail:";
    /** 防雪崩：过期时间 = 30分钟 + 0~5分钟随机值 */
    public static final long CACHE_NULL_TTL = 30L + ThreadLocalRandom.current().nextLong(6);
    public static final String VENUE_SLOTS_PREFIX = "venue:slots:";
    public static final long SLOT_NULL_TTL = 10L;
    public static final String RESERVATION_PREFIX = "reservation:";
    public static final long EMPTY_TTL = 2L;
    public static final String STOCK_VENUE_PREFIX = "stock:venue:";
    public static final String LOCK_PREHEAT_STOCK = "lock:task:preheat_stock";
    public static final String HOT_RANK_KEY = "rank:venue:hot";
    public static final String ORDER_DELAY_QUEUE = "queue:order:delay";
    /** 令牌版本号，key = auth:token-version:{userId}（改密码/退出登录时 +1，旧 Token 立即失效） */
    public static final String AUTH_TOKEN_VERSION_PREFIX = "auth:token-version:";


    /** AI 预约草案确认令牌，key = ai:draft:confirm:{userId}:{token} */
    public static final String AI_DRAFT_CONFIRM_PREFIX = "ai:draft:confirm:";
    /** AI 会话归属校验，key = ai:conv:owner:{conversationId} -> userId */
    public static final String AI_CONVERSATION_OWNER_PREFIX = "ai:conv:owner:";
    /** AI 会话记忆，key = ai:memory:{conversationId}（conversationId 已通过归属表校验） */
    public static final String AI_MEMORY_PREFIX = "ai:memory:";
    /** AI 接口限流，key = ai:rate:{userId}:{yyyyMMddHHmm} */
    public static final String AI_RATE_LIMIT_PREFIX = "ai:rate:";
}

