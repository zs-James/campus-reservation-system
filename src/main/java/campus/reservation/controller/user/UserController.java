package campus.reservation.controller.user;

import campus.reservation.common.result.Result;
import campus.reservation.dto.PasswordUpdateDTO;
import campus.reservation.dto.UserUpdateDTO;
import campus.reservation.service.UserService;
import campus.reservation.vo.UserInfoVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "用户管理相关接口")
public class UserController {

    private final UserService userService;

    @GetMapping("/info")
    @Operation(summary = "获取当前登录用户信息")
    public Result<UserInfoVO> getUserInfo() {
        return Result.success(userService.getUserInfo());
    }

    @PutMapping("/info")
    @Operation(summary = "修改个人基本资料")
    public Result<Void> updateUserInfo(@Valid @RequestBody UserUpdateDTO userUpdateDTO) {
        userService.updateUserInfo(userUpdateDTO);
        return Result.success();
    }

    @Operation(summary = "修改个人密码")
    @PutMapping("/password")
    public Result<Void> updatePassword(@Valid @RequestBody PasswordUpdateDTO passwordUpdateDTO) {
        // 不要打印 DTO（含旧密码/新密码）
        userService.updatePassword(passwordUpdateDTO);
        return Result.success();
    }
}
