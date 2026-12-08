package campus.reservation.controller.user;

import campus.reservation.common.result.Result;
import campus.reservation.dto.LoginDTO;
import campus.reservation.dto.RegisterDTO;
import campus.reservation.service.UserService;
import campus.reservation.vo.LoginVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@Slf4j
@RequiredArgsConstructor
@Tag(name = "用户认证相关接口")
public class AuthController {

    private final UserService userService;

    @Operation(summary = "用户注册")
    @PostMapping("/register")
    public Result<Void> register(@Valid @RequestBody RegisterDTO dto) {
        // 注意：不要打印 dto 本身。@Data 的 toString() 会把密码打出来。
        log.info("用户注册，username={}", dto.getUsername());
        userService.register(dto);
        return Result.success();
    }

    @Operation(summary = "用户登录")
    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginDTO dto) {
        log.info("用户登录，username={}", dto.getUsername());
        return Result.success(userService.login(dto));
    }

    @Operation(summary = "退出登录（使当前用户所有 Token 失效）")
    @PostMapping("/logout")
    public Result<Void> logout() {
        userService.logout();
        return Result.success();
    }
}
