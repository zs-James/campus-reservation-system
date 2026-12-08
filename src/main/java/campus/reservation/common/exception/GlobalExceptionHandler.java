package campus.reservation.common.exception;

import campus.reservation.common.result.Result;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

/**
 * 全局异常处理。
 *
 * 原实现的问题：
 *   1. 没有 @RestControllerAdvice —— 这个类只是个普通 Bean，所有 @ExceptionHandler 都不会生效；
 *   2. 把 RuntimeException 全部当业务错误返回 e.getMessage()，会把 SQL 异常、NPE 信息直接暴露给前端。
 *
 * 处理原则：
 *   - 业务异常 -> 原样返回 message（我们自己写的，安全）
 *   - 参数异常 -> 返回第一条校验提示
 *   - 其他异常 -> 记录完整堆栈，只给前端一句"系统繁忙"
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 1. 业务异常：最常见的分支，放最前面 */
    @ExceptionHandler(BusinessException.class)
    public Result<?> handleBusiness(BusinessException e) {
        log.warn("业务异常: {}", e.getMessage());
        return Result.error(e.getMessage());
    }

    /** 2. @RequestBody 上的 @Valid 校验失败 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<?> handleMethodArgumentNotValid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));
        log.warn("参数校验失败: {}", msg);
        return Result.error(msg.isEmpty() ? "参数不合法" : msg);
    }

    /** 3. 表单/查询对象绑定校验失败（GET 请求绑定 DTO 时走这里） */
    @ExceptionHandler(BindException.class)
    public Result<?> handleBind(BindException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));
        log.warn("参数绑定失败: {}", msg);
        return Result.error(msg.isEmpty() ? "参数不合法" : msg);
    }

    /** 4. 方法参数（@RequestParam / @PathVariable）上的约束校验失败 */
    @ExceptionHandler(ConstraintViolationException.class)
    public Result<?> handleConstraintViolation(ConstraintViolationException e) {
        String msg = e.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.joining("; "));
        log.warn("参数约束校验失败: {}", msg);
        return Result.error(msg.isEmpty() ? "参数不合法" : msg);
    }

    /** 5. 缺少必填参数 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<?> handleMissingParam(MissingServletRequestParameterException e) {
        return Result.error("缺少必填参数: " + e.getParameterName());
    }

    /** 6. 参数类型不对，比如 id 传了 "abc" */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Result<?> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return Result.error("参数 " + e.getName() + " 格式不正确");
    }

    /** 7. 请求体不是合法 JSON / 日期格式错误 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result<?> handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return Result.error("请求参数格式不正确，请检查 JSON 或日期格式(yyyy-MM-dd)");
    }

    /** 8. 请求方法不支持 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Result<?> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return Result.error("不支持的请求方法: " + e.getMethod());
    }

    /** 9. 兜底：真正的未预期异常，堆栈进日志，前端只看到统一提示 */
    @ExceptionHandler(Exception.class)
    public Result<?> handleUnexpected(Exception e) {
        log.error("系统异常", e);
        return Result.error("系统繁忙，请稍后再试");
    }
}
