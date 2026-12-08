package campus.reservation.interceptor;

import campus.reservation.common.result.Result;
import campus.reservation.common.utils.JwtUtil;
import campus.reservation.common.utils.UserContext;
import campus.reservation.entity.User;
import campus.reservation.mapper.UserMapper;
import campus.reservation.service.TokenVersionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * 鉴权拦截器（改进版）
 *
 * 相比原实现修掉了 4 个问题：
 * 1. 校验顺序：先解析 -> 查用户 -> 校验状态 -> 校验版本 -> 校验角色，**全部通过后才写 ThreadLocal**；
 * 2. 原来 return false 之前已经写入 UserContext，afterCompletion 不会执行，线程复用时会造成"串号"；
 *    现在所有失败分支都先 UserContext.remove()；
 * 3. 每个请求都校验用户是否被禁用（原来只在 admin 路径查库）；
 * 4. 失败时返回统一 JSON 而不是空 body，前端能拿到提示。
 */
@Component
@RequiredArgsConstructor
public class JwtInterceptor implements HandlerInterceptor {

    private static final String ADMIN_PREFIX = "/api/admin/";

    private final JwtUtil jwtUtil;
    private final UserMapper userMapper;
    private final TokenVersionService tokenVersionService;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        // 防御性清理：Tomcat 线程池会复用线程，上一条请求残留必须清掉
        UserContext.remove();

        String token = request.getHeader("Authorization");
        if (token == null || token.isBlank()) {
            return reject(response, 401, "未登录或登录已过期");
        }
        if (token.startsWith("Bearer ")) {
            token = token.substring(7);
        }

        Claims claims;
        try {
            claims = jwtUtil.parse(token);
        } catch (Exception e) {
            return reject(response, 401, "登录已过期，请重新登录");
        }

        Long userId = jwtUtil.getUserId(claims);
        int tokenVersion = jwtUtil.getTokenVersion(claims);

        User user = userMapper.selectById(userId);
        if (user == null) {
            return reject(response, 401, "账号不存在");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            return reject(response, 401, "账号已被禁用，请联系管理员");
        }
        int currentVersion = tokenVersionService.getVersion(userId);
        if (tokenVersion != currentVersion) {
            // 改过密码 / 主动退出 / 被踢下线
            return reject(response, 401, "登录状态已失效，请重新登录");
        }
        if (request.getRequestURI().startsWith(ADMIN_PREFIX)
                && (user.getRole() == null || user.getRole() != 1)) {
            return reject(response, 403, "无管理员权限");
        }

        // 所有校验通过，最后才写入上下文
        UserContext.setUserId(userId);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        UserContext.remove();
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws IOException {
        UserContext.remove();
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Result.error(message)));
        return false;
    }
}

