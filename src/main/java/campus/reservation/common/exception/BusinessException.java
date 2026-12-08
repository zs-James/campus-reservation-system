package campus.reservation.common.exception;
/**
 * 业务异常。
 * 必须继承 RuntimeException：① 不改方法签名；② 能被 @Transactional 回滚（默认只回滚 RuntimeException）。
 * 原实现是空类，继承 Object，导致 throw new BusinessException(...) 编译不过，
 * 而且即使能抛也不会触发事务回滚。
 */

public class BusinessException extends RuntimeException {
    /** 业务错误码，默认 0（沿用你项目 Result 里"0 表示失败"的约定） */
    private final int code;

    public BusinessException(String message) {
        super(message);
        this.code = 0;
    }

    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
        this.code = 0;
    }

    public int getCode() {
        return code;
    }
}
